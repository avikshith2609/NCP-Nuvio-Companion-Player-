package com.brouken.player.picture.upscale;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The GL passes that run mpv user shaders (FSRCNNX, Anime4K) on one video frame, worked out for one
 * frame size: each pass's GLSL (mpv's macros put in front of the shader's own code), the textures it
 * reads and the one it writes, with textures reused once nothing reads them any more. Plain Java: the
 * GL calls are in {@link Upscaler}, and the same plan runs in a browser (WebGL 2) for tests.
 *
 * <p>Two ways through:
 * <ul>
 *   <li>{@link Path#LUMA} (FSRCNNX): the network sharpens only the brightness (Y'). The colour comes
 *   from the picture scaled plainly, with the network's brightness put in its place (as mpv does).</li>
 *   <li>{@link Path#RGB} (Anime4K): the network works on the colour picture.</li>
 * </ul>
 *
 * <p>SDR frames come in as they are coded (gamma), as the networks were trained. HDR frames come in
 * linear (Media3 linearises them, 1.0 = 1000 nits); they are coded to PQ for the networks, as mpv sees
 * HDR10, and back to linear after.
 *
 * <p>mpv's texture coordinates have their origin top left and GL's bottom left: positions are turned
 * over in the macros so the networks see the picture the right way up.
 */
public final class UpscalePlan {

    /** Media3's frame, as a texture. */
    public static final int INPUT = -1;
    /** The framebuffer Media3 gives for the result. */
    public static final int OUTPUT = -2;

    public enum Path {LUMA, RGB}

    public static final class Bind {
        public final String name;
        public final int texture;
        public final int width;
        public final int height;

        Bind(String name, int texture, int width, int height) {
            this.name = name;
            this.texture = texture;
            this.width = width;
            this.height = height;
        }
    }

    public static final class Step {
        public final String desc;
        public final String fragment;
        public final int target;
        public final int width;
        public final int height;
        public final List<Bind> binds;

        Step(String desc, String fragment, int target, int width, int height, List<Bind> binds) {
            this.desc = desc;
            this.fragment = fragment;
            this.target = target;
            this.width = width;
            this.height = height;
            this.binds = binds;
        }
    }

    public static final String VERTEX = ""
            + "#version 300 es\n"
            + "in vec2 ncp_vertex;\n"
            + "void main() {\n"
            + "    gl_Position = vec4(ncp_vertex, 0.0, 1.0);\n"
            + "}\n";

    /** Sizes {width, height} of the textures the steps use (by index). */
    public final List<int[]> textures = new ArrayList<>();
    public final List<Step> steps = new ArrayList<>();
    public final int inputWidth;
    public final int inputHeight;
    public final int targetWidth;
    public final int targetHeight;
    public int outputWidth;
    public int outputHeight;
    /** Whether any of the shaders' passes run (they don't when the screen isn't much bigger). */
    public boolean upscales;

    private UpscalePlan(int inputWidth, int inputHeight, int targetWidth, int targetHeight) {
        this.inputWidth = inputWidth;
        this.inputHeight = inputHeight;
        this.targetWidth = targetWidth;
        this.targetHeight = targetHeight;
    }

    private static final class Value {
        final int width;
        final int height;
        int lastRead = -1;
        int texture;

        Value(int width, int height, int texture) {
            this.width = width;
            this.height = height;
            this.texture = texture;
        }
    }

    private static final class Ref {
        final Value value;
        final String swizzle;

        Ref(Value value, String swizzle) {
            this.value = value;
            this.swizzle = swizzle;
        }
    }

    private static final class Pending {
        final String desc;
        final String body;
        final String hook;
        final Value out;
        final List<String> bindNames = new ArrayList<>();
        final List<Ref> bindRefs = new ArrayList<>();

        Pending(String desc, String body, String hook, Value out) {
            this.desc = desc;
            this.body = body;
            this.hook = hook;
            this.out = out;
        }
    }

    private static final int UNASSIGNED = Integer.MIN_VALUE;

    /**
     * @param passes the shaders' passes, in order (only those hooking LUMA for {@link Path#LUMA},
     *               MAIN for {@link Path#RGB}, run)
     * @param targetWidth the screen (mpv's OUTPUT): passes whose WHEN asks for a bigger screen are left out
     */
    public static UpscalePlan build(List<MpvShader.Pass> passes, Path path, boolean hdr,
                                    int inputWidth, int inputHeight, int targetWidth, int targetHeight) {
        final UpscalePlan plan = new UpscalePlan(inputWidth, inputHeight, targetWidth, targetHeight);
        final List<Pending> pending = new ArrayList<>();
        final Map<String, Ref> names = new HashMap<>();
        final Value input = new Value(inputWidth, inputHeight, INPUT);
        final String hookName = path == Path.LUMA ? "LUMA" : "MAIN";

        final Value prepared = new Value(inputWidth, inputHeight, UNASSIGNED);
        final Pending prepare = new Pending("prepare", prepareBody(path, hdr), null, prepared);
        prepare.bindNames.add("INPUT");
        prepare.bindRefs.add(new Ref(input, "rgba"));
        pending.add(prepare);
        names.put("MAIN", new Ref(prepared, "rgba"));
        if (path == Path.LUMA) {
            // Y' rides in the alpha channel
            names.put("LUMA", new Ref(prepared, "aaaa"));
        }

        for (MpvShader.Pass pass : passes) {
            if (!pass.hooks.contains(hookName)) {
                continue;
            }
            final Ref hooked = names.get(hookName);
            final Map<String, int[]> sizes = new HashMap<>();
            for (Map.Entry<String, Ref> entry : names.entrySet()) {
                sizes.put(entry.getKey(), new int[]{entry.getValue().value.width, entry.getValue().value.height});
            }
            sizes.put("HOOKED", new int[]{hooked.value.width, hooked.value.height});
            sizes.put("OUTPUT", new int[]{targetWidth, targetHeight});
            sizes.put("NATIVE_CROPPED", new int[]{inputWidth, inputHeight});
            if (pass.when != null && MpvShader.eval(pass.when, sizes) == 0f) {
                continue;
            }
            final int width = pass.width != null ? Math.round(MpvShader.eval(pass.width, sizes)) : hooked.value.width;
            final int height = pass.height != null ? Math.round(MpvShader.eval(pass.height, sizes)) : hooked.value.height;
            if (width <= 0 || height <= 0 || width > 16384 || height > 16384) {
                throw new MpvShader.ParseException("Bad size " + width + "x" + height + " for " + pass.desc);
            }
            final Pending step = new Pending(pass.desc, pass.body, hookName, new Value(width, height, UNASSIGNED));
            for (String bind : pass.binds) {
                final Ref ref = "HOOKED".equals(bind) ? hooked : names.get(bind);
                if (ref == null) {
                    throw new MpvShader.ParseException("Unknown texture " + bind + " in " + pass.desc);
                }
                step.bindNames.add(bind);
                step.bindRefs.add(ref);
            }
            pending.add(step);
            names.put(pass.save != null ? pass.save : hookName, new Ref(step.out, "rgba"));
            plan.upscales = true;
        }

        final Ref main = names.get("MAIN");
        final Ref result = names.get(hookName);
        final Pending output = new Pending("output", outputBody(path, hdr), null, null);
        output.bindNames.add("MAIN");
        output.bindRefs.add(main);
        if (path == Path.LUMA) {
            output.bindNames.add("LUMA");
            output.bindRefs.add(result);
        }
        pending.add(output);
        plan.outputWidth = result.value.width;
        plan.outputHeight = result.value.height;

        // Last reader of each texture
        for (int i = 0; i < pending.size(); i++) {
            for (Ref ref : pending.get(i).bindRefs) {
                ref.value.lastRead = Math.max(ref.value.lastRead, i);
            }
        }
        // Textures: reused once nothing reads what they hold
        final List<Integer> free = new ArrayList<>();
        final List<Value> owners = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            final Pending step = pending.get(i);
            int target = OUTPUT;
            if (step.out != null) {
                target = -1;
                for (int f = 0; f < free.size(); f++) {
                    final int[] size = plan.textures.get(free.get(f));
                    if (size[0] == step.out.width && size[1] == step.out.height) {
                        target = free.remove(f);
                        break;
                    }
                }
                if (target < 0) {
                    target = plan.textures.size();
                    plan.textures.add(new int[]{step.out.width, step.out.height});
                    owners.add(null);
                }
                step.out.texture = target;
                owners.set(target, step.out);
            }
            final List<Bind> binds = new ArrayList<>();
            for (int b = 0; b < step.bindNames.size(); b++) {
                final Value value = step.bindRefs.get(b).value;
                binds.add(new Bind(step.bindNames.get(b), value.texture, value.width, value.height));
            }
            plan.steps.add(new Step(step.desc, fragment(step, hdr, path), target,
                    step.out != null ? step.out.width : plan.outputWidth,
                    step.out != null ? step.out.height : plan.outputHeight, binds));
            for (int t = 0; t < owners.size(); t++) {
                final Value owner = owners.get(t);
                if (owner != null && owner.lastRead <= i && !free.contains(t)) {
                    free.add(t);
                    owners.set(t, null);
                }
            }
        }
        return plan;
    }

    private static String prepareBody(Path path, boolean hdr) {
        return "vec4 hook() {\n"
                + "    vec3 rgb = INPUT_tex(INPUT_pos).rgb;\n"
                + (hdr ? "    rgb = ncp_pqOetf(max(rgb, 0.0) * 0.1);\n" : "    rgb = clamp(rgb, 0.0, 1.0);\n")
                + (path == Path.LUMA ? "    return vec4(rgb, dot(rgb, NCP_LUMA));\n" : "    return vec4(rgb, 1.0);\n")
                + "}\n";
    }

    private static String outputBody(Path path, boolean hdr) {
        return "vec4 hook() {\n"
                + "    vec4 picture = MAIN_tex(MAIN_pos);\n"
                + "    vec3 rgb = picture.rgb;\n"
                + (path == Path.LUMA ? "    rgb += vec3(LUMA_tex(LUMA_pos).x - picture.a);\n" : "")
                + (hdr ? "    rgb = ncp_pqEotf(rgb) * 10.0;\n" : "    rgb = clamp(rgb, 0.0, 1.0);\n")
                + "    return vec4(rgb, 1.0);\n"
                + "}\n";
    }

    private static String fragment(Pending step, boolean hdr, Path path) {
        final StringBuilder glsl = new StringBuilder(step.body.length() + 4096);
        glsl.append("#version 300 es\n")
                .append("precision highp float;\n")
                .append("precision highp int;\n")
                .append("precision highp sampler2D;\n")
                .append("out vec4 ncp_FragColor;\n")
                .append("uniform vec2 ncp_target;\n")
                .append("uniform vec2 target_size;\n")
                .append("uniform vec2 input_size;\n")
                .append("uniform int frame;\n")
                .append("uniform float random;\n")
                .append("vec2 ncp_pos;\n")
                .append("vec2 ncp_flip(vec2 p) { return vec2(p.x, 1.0 - p.y); }\n")
                .append(hdr ? "const vec3 NCP_LUMA = vec3(0.2627, 0.6780, 0.0593);\n"
                        : "const vec3 NCP_LUMA = vec3(0.2126, 0.7152, 0.0722);\n")
                .append("const float NCP_M1 = 0.1593017578125;\n")
                .append("const float NCP_M2 = 78.84375;\n")
                .append("const float NCP_C1 = 0.8359375;\n")
                .append("const float NCP_C2 = 18.8515625;\n")
                .append("const float NCP_C3 = 18.6875;\n")
                .append("vec3 ncp_pqOetf(vec3 l) {\n")
                .append("    vec3 p = pow(max(l, 0.0), vec3(NCP_M1));\n")
                .append("    return pow((NCP_C1 + NCP_C2 * p) / (1.0 + NCP_C3 * p), vec3(NCP_M2));\n")
                .append("}\n")
                .append("vec3 ncp_pqEotf(vec3 e) {\n")
                .append("    vec3 p = pow(clamp(e, 0.0, 1.0), vec3(1.0 / NCP_M2));\n")
                .append("    return pow(max(p - NCP_C1, 0.0) / (NCP_C2 - NCP_C3 * p), vec3(1.0 / NCP_M1));\n")
                .append("}\n");
        boolean hookedBound = false;
        for (int b = 0; b < step.bindNames.size(); b++) {
            final String name = step.bindNames.get(b);
            hookedBound |= "HOOKED".equals(name);
            final String swizzle = step.bindRefs.get(b).swizzle;
            glsl.append("uniform sampler2D ").append(name).append("_raw;\n")
                    .append("uniform vec2 ").append(name).append("_size;\n")
                    .append("uniform vec2 ").append(name).append("_pt;\n")
                    .append("#define ").append(name).append("_pos ncp_pos\n")
                    .append("#define ").append(name).append("_mul 1.0\n")
                    .append("#define ").append(name).append("_rot mat2(1.0, 0.0, 0.0, 1.0)\n")
                    .append("#define ").append(name).append("_off vec2(0.0)\n")
                    .append("#define ").append(name).append("_tex(pos) (texture(").append(name)
                    .append("_raw, ncp_flip(pos)).").append(swizzle).append(")\n")
                    // (written out, not through _tex: some GLSL preprocessors split vec2(-2,-2) when one
                    // macro hands it on to another)
                    .append("#define ").append(name).append("_texOff(off) (texture(").append(name)
                    .append("_raw, ncp_flip(ncp_pos + ").append(name).append("_pt * vec2(off))).").append(swizzle).append(")\n");
        }
        if (step.hook != null && !hookedBound && step.bindNames.contains(step.hook)) {
            for (String suffix : new String[]{"raw", "size", "pt", "pos", "mul", "rot", "off"}) {
                glsl.append(String.format(Locale.ROOT, "#define HOOKED_%s %s_%s\n", suffix, step.hook, suffix));
            }
            final String swizzle = step.bindRefs.get(step.bindNames.indexOf(step.hook)).swizzle;
            glsl.append("#define HOOKED_tex(pos) (texture(").append(step.hook).append("_raw, ncp_flip(pos)).")
                    .append(swizzle).append(")\n")
                    .append("#define HOOKED_texOff(off) (texture(").append(step.hook).append("_raw, ncp_flip(ncp_pos + ")
                    .append(step.hook).append("_pt * vec2(off))).").append(swizzle).append(")\n");
        }
        glsl.append("#line 1\n").append(step.body).append('\n')
                .append("void main() {\n")
                .append("    ncp_pos = vec2(gl_FragCoord.x, ncp_target.y - gl_FragCoord.y) / ncp_target;\n")
                .append("    ncp_FragColor = hook();\n")
                .append("}\n");
        return glsl.toString();
    }

    /** One line a step, for logs. */
    public String describe() {
        final StringBuilder text = new StringBuilder();
        text.append(String.format(Locale.ROOT, "%dx%d -> %dx%d (screen %dx%d), %d textures\n", inputWidth, inputHeight,
                outputWidth, outputHeight, targetWidth, targetHeight, textures.size()));
        for (Step step : steps) {
            text.append(String.format(Locale.ROOT, "  %-40s %4dx%-4d -> %s", step.desc, step.width, step.height,
                    step.target == OUTPUT ? "out" : "t" + step.target));
            for (Bind bind : step.binds) {
                text.append(' ').append(bind.name).append('=').append(bind.texture == INPUT ? "in" : "t" + bind.texture);
            }
            text.append('\n');
        }
        return text.toString();
    }
}
