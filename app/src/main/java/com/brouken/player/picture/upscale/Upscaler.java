package com.brouken.player.picture.upscale;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.util.Log;

import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BaseGlShaderProgram;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI upscaling, on the GPU, as one of Media3's video effects: FSRCNNX (igv, LGPL-3.0) for films and
 * series, Anime4K (bloc97, MIT) for anime. Both are small neural networks written as mpv user shaders;
 * their files ship unchanged in assets/upscale and run here through {@link UpscalePlan}. Each doubles the
 * picture's size; Media3 then scales the result to the screen.
 *
 * <p>SDR and HDR10/HLG (coded to PQ for the networks). Not Dolby Vision: the player keeps it away.
 */
public final class Upscaler {

    private static final String TAG = "Upscaler";

    public enum Model {FILM, ANIME}

    public enum Quality {STANDARD, HIGH}

    /** What the running upscaler reports; written on the GL thread, read anywhere. */
    public static final class Stats {
        /** Frames go through the network (not just through). */
        public volatile boolean upscaling;
        public volatile int inputWidth;
        public volatile int inputHeight;
        public volatile int outputWidth;
        public volatile int outputHeight;
        /** GPU time per frame (milliseconds, averaged); -1 when the GPU can't tell. */
        public volatile float gpuMs = -1f;
        /** Time between frames in the video (microseconds, averaged). */
        public volatile long frameUs;
        public volatile long frames;
        public volatile Model model;
        public volatile Quality quality;
        /** The program writing these (an old one, released after a change, leaves them alone). */
        volatile Object owner;

        public void reset() {
            upscaling = false;
            inputWidth = inputHeight = outputWidth = outputHeight = 0;
            gpuMs = -1f;
            frameUs = 0;
            frames = 0;
        }
    }

    private Upscaler() {
    }

    /** The shader files, in the order they run. */
    public static String[] files(Model model, Quality quality) {
        if (model == Model.ANIME) {
            return quality == Quality.HIGH
                    ? new String[]{"Anime4K_Restore_CNN_M.glsl", "Anime4K_Upscale_CNN_x2_VL.glsl"}
                    : new String[]{"Anime4K_Restore_CNN_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl"};
        }
        return new String[]{quality == Quality.HIGH ? "FSRCNNX_x2_16-0-4-1.glsl" : "FSRCNNX_x2_8-0-4-1.glsl"};
    }

    public static String name(Model model, Quality quality) {
        if (model == Model.ANIME) {
            return quality == Quality.HIGH ? "Anime4K (VL)" : "Anime4K (M)";
        }
        return quality == Quality.HIGH ? "FSRCNNX 16" : "FSRCNNX 8";
    }

    /** mpv's own rule (the shaders' WHEN): worth it only when the screen is clearly bigger. */
    public static float minScale(Model model) {
        return model == Model.ANIME ? 1.2f : 1.3f;
    }

    private static final Map<String, List<MpvShader.Pass>> cache = new HashMap<>();

    /** The shaders' passes (read once). */
    public static synchronized List<MpvShader.Pass> load(Context context, Model model, Quality quality) throws IOException {
        final List<MpvShader.Pass> passes = new ArrayList<>();
        for (String file : files(model, quality)) {
            List<MpvShader.Pass> parsed = cache.get(file);
            if (parsed == null) {
                try (InputStream in = context.getAssets().open("upscale/" + file)) {
                    final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    final byte[] buffer = new byte[65536];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        bytes.write(buffer, 0, read);
                    }
                    parsed = MpvShader.parse(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                }
                cache.put(file, parsed);
            }
            passes.addAll(parsed);
        }
        return passes;
    }

    /**
     * The effect. {@code targetWidth} x {@code targetHeight}: the screen the picture fills (mpv's OUTPUT).
     *
     * @throws IOException when the shaders can't be read
     */
    public static GlEffect effect(Context context, Model model, Quality quality, int targetWidth, int targetHeight,
                                  Stats stats) throws IOException {
        final List<MpvShader.Pass> passes = load(context.getApplicationContext(), model, quality);
        final UpscalePlan.Path path = model == Model.ANIME ? UpscalePlan.Path.RGB : UpscalePlan.Path.LUMA;
        return new GlEffect() {
            @Override
            public GlShaderProgram toGlShaderProgram(Context context, boolean useHdr) throws VideoFrameProcessingException {
                stats.model = model;
                stats.quality = quality;
                return new Program(passes, path, useHdr, targetWidth, targetHeight, stats);
            }

            @Override
            public boolean isNoOp(int inputWidth, int inputHeight) {
                try {
                    return !UpscalePlan.build(passes, path, false, inputWidth, inputHeight, targetWidth, targetHeight).upscales;
                } catch (RuntimeException e) {
                    return true;
                }
            }
        };
    }

    // GL_EXT_disjoint_timer_query
    private static final int GL_TIME_ELAPSED_EXT = 0x88BF;
    private static final int GL_GPU_DISJOINT_EXT = 0x8FBB;

    private static final class Pass {
        final int program;
        final int vertexLocation;
        final int targetLocation;
        final int outputSizeLocation;
        final int inputSizeLocation;
        final int[] samplerLocations;
        final int[] sizeLocations;
        final int[] ptLocations;

        Pass(int program, UpscalePlan.Step step) {
            this.program = program;
            vertexLocation = GLES20.glGetAttribLocation(program, "ncp_vertex");
            targetLocation = GLES20.glGetUniformLocation(program, "ncp_target");
            outputSizeLocation = GLES20.glGetUniformLocation(program, "target_size");
            inputSizeLocation = GLES20.glGetUniformLocation(program, "input_size");
            final int count = step.binds.size();
            samplerLocations = new int[count];
            sizeLocations = new int[count];
            ptLocations = new int[count];
            for (int i = 0; i < count; i++) {
                final String name = step.binds.get(i).name;
                samplerLocations[i] = GLES20.glGetUniformLocation(program, name + "_raw");
                sizeLocations[i] = GLES20.glGetUniformLocation(program, name + "_size");
                ptLocations[i] = GLES20.glGetUniformLocation(program, name + "_pt");
            }
        }
    }

    private static final class Program extends BaseGlShaderProgram {
        private final List<MpvShader.Pass> passes;
        private final UpscalePlan.Path path;
        private final boolean hdr;
        private final int targetWidth;
        private final int targetHeight;
        private final Stats stats;

        private UpscalePlan plan;
        private final List<Pass> glPasses = new ArrayList<>();
        /** Programs by their fragment shader, kept when the frame size changes. */
        private final Map<String, Integer> programs = new HashMap<>();
        private int vertexShader;
        private int[] textures = new int[0];
        private int[] framebuffers = new int[0];
        private int vertexBuffer;
        private int maxBinds = 1;

        private boolean timers;
        private final int[] queries = new int[4];
        private final boolean[] queryPending = new boolean[4];
        private int queryNext;
        private long lastPtsUs = Long.MIN_VALUE;

        Program(List<MpvShader.Pass> passes, UpscalePlan.Path path, boolean hdr, int targetWidth, int targetHeight,
                Stats stats) {
            super(/* useHighPrecisionColorComponents= */ hdr, /* texturePoolCapacity= */ 1);
            this.passes = passes;
            this.path = path;
            this.hdr = hdr;
            this.targetWidth = targetWidth;
            this.targetHeight = targetHeight;
            this.stats = stats;
        }

        @Override
        public Size configure(int inputWidth, int inputHeight) throws VideoFrameProcessingException {
            try {
                releaseFrameObjects();
                plan = UpscalePlan.build(passes, path, hdr, inputWidth, inputHeight, targetWidth, targetHeight);
                Log.i(TAG, (hdr ? "HDR " : "SDR ") + plan.describe());
                if (vertexShader == 0) {
                    vertexShader = compile(GLES20.GL_VERTEX_SHADER, UpscalePlan.VERTEX);
                    final FloatBuffer quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                    quad.put(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f}).position(0);
                    final int[] buffer = new int[1];
                    GLES20.glGenBuffers(1, buffer, 0);
                    vertexBuffer = buffer[0];
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vertexBuffer);
                    GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 8 * 4, quad, GLES20.GL_STATIC_DRAW);
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
                    final String extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS);
                    timers = extensions != null && extensions.contains("GL_EXT_disjoint_timer_query");
                    if (timers) {
                        GLES30.glGenQueries(queries.length, queries, 0);
                    }
                }
                textures = new int[plan.textures.size()];
                framebuffers = new int[plan.textures.size()];
                for (int i = 0; i < textures.length; i++) {
                    final int[] size = plan.textures.get(i);
                    // RGBA16F: the networks' values go below 0 and above 1
                    textures[i] = GlUtil.createTexture(size[0], size[1], /* useHighPrecisionColorComponents= */ true);
                    setSampling(textures[i]);
                    framebuffers[i] = GlUtil.createFboForTexture(textures[i]);
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffers[i]);
                    final int status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
                    if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                        throw new VideoFrameProcessingException("Half-float framebuffer not supported: " + status);
                    }
                }
                maxBinds = 1;
                for (UpscalePlan.Step step : plan.steps) {
                    maxBinds = Math.max(maxBinds, step.binds.size());
                    Integer program = programs.get(step.fragment);
                    if (program == null) {
                        program = link(step);
                        programs.put(step.fragment, program);
                    }
                    glPasses.add(new Pass(program, step));
                }
                GlUtil.checkGlError();
            } catch (GlUtil.GlException | RuntimeException e) {
                throw new VideoFrameProcessingException(e);
            }
            stats.owner = this;
            stats.inputWidth = inputWidth;
            stats.inputHeight = inputHeight;
            stats.outputWidth = plan.outputWidth;
            stats.outputHeight = plan.outputHeight;
            stats.upscaling = plan.upscales;
            return new Size(plan.outputWidth, plan.outputHeight);
        }

        private static void setSampling(int texture) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        }

        private static int compile(int type, String source) {
            final int shader = GLES20.glCreateShader(type);
            GLES20.glShaderSource(shader, source);
            GLES20.glCompileShader(shader);
            final int[] status = new int[1];
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
            if (status[0] != GLES20.GL_TRUE) {
                final String log = GLES20.glGetShaderInfoLog(shader);
                GLES20.glDeleteShader(shader);
                throw new IllegalStateException("Shader: " + log);
            }
            return shader;
        }

        private int link(UpscalePlan.Step step) {
            final int fragment;
            try {
                fragment = compile(GLES20.GL_FRAGMENT_SHADER, step.fragment);
            } catch (IllegalStateException e) {
                throw new IllegalStateException(step.desc + ": " + e.getMessage());
            }
            final int program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, vertexShader);
            GLES20.glAttachShader(program, fragment);
            GLES20.glLinkProgram(program);
            GLES20.glDeleteShader(fragment);
            final int[] status = new int[1];
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0);
            if (status[0] != GLES20.GL_TRUE) {
                final String log = GLES20.glGetProgramInfoLog(program);
                GLES20.glDeleteProgram(program);
                throw new IllegalStateException(step.desc + ": " + log);
            }
            return program;
        }

        @Override
        public void drawFrame(int inputTexId, long presentationTimeUs) throws VideoFrameProcessingException {
            try {
                final int[] binding = new int[1];
                GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, binding, 0);
                readTimers();
                final int query = beginTimer();
                setSampling(inputTexId);
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vertexBuffer);
                for (int s = 0; s < plan.steps.size(); s++) {
                    final UpscalePlan.Step step = plan.steps.get(s);
                    final Pass pass = glPasses.get(s);
                    GLES20.glUseProgram(pass.program);
                    GLES20.glEnableVertexAttribArray(pass.vertexLocation);
                    GLES20.glVertexAttribPointer(pass.vertexLocation, 2, GLES20.GL_FLOAT, false, 0, 0);
                    GLES20.glUniform2f(pass.targetLocation, step.width, step.height);
                    GLES20.glUniform2f(pass.outputSizeLocation, targetWidth, targetHeight);
                    GLES20.glUniform2f(pass.inputSizeLocation, plan.inputWidth, plan.inputHeight);
                    for (int b = 0; b < step.binds.size(); b++) {
                        final UpscalePlan.Bind bind = step.binds.get(b);
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + b);
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,
                                bind.texture == UpscalePlan.INPUT ? inputTexId : textures[bind.texture]);
                        GLES20.glUniform1i(pass.samplerLocations[b], b);
                        GLES20.glUniform2f(pass.sizeLocations[b], bind.width, bind.height);
                        GLES20.glUniform2f(pass.ptLocations[b], 1f / bind.width, 1f / bind.height);
                    }
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,
                            step.target == UpscalePlan.OUTPUT ? binding[0] : framebuffers[step.target]);
                    GLES20.glViewport(0, 0, step.width, step.height);
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
                    GLES20.glDisableVertexAttribArray(pass.vertexLocation);
                }
                // Leave GL as Media3's own passes expect it
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
                for (int b = maxBinds - 1; b >= 0; b--) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + b);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
                }
                endTimer(query);
                GlUtil.checkGlError();
            } catch (GlUtil.GlException | RuntimeException e) {
                throw new VideoFrameProcessingException(e, presentationTimeUs);
            }
            if (stats.owner != this) {
                return;
            }
            if (lastPtsUs != Long.MIN_VALUE) {
                final long gap = presentationTimeUs - lastPtsUs;
                if (gap > 0 && gap < 200_000) {
                    stats.frameUs = stats.frameUs == 0 ? gap : (stats.frameUs * 7 + gap) / 8;
                }
            }
            lastPtsUs = presentationTimeUs;
            stats.frames++;
        }

        private int beginTimer() {
            if (!timers || queryPending[queryNext]) {
                return -1;
            }
            final int index = queryNext;
            GLES30.glBeginQuery(GL_TIME_ELAPSED_EXT, queries[index]);
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                timers = false;
                return -1;
            }
            queryNext = (queryNext + 1) % queries.length;
            return index;
        }

        private void endTimer(int index) {
            if (index < 0) {
                return;
            }
            GLES30.glEndQuery(GL_TIME_ELAPSED_EXT);
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                timers = false;
                return;
            }
            queryPending[index] = true;
        }

        private void readTimers() {
            if (!timers) {
                return;
            }
            final int[] value = new int[1];
            for (int i = 0; i < queries.length; i++) {
                if (!queryPending[i]) {
                    continue;
                }
                GLES30.glGetQueryObjectuiv(queries[i], GLES30.GL_QUERY_RESULT_AVAILABLE, value, 0);
                if (value[0] == 0) {
                    continue;
                }
                GLES30.glGetQueryObjectuiv(queries[i], GLES30.GL_QUERY_RESULT, value, 0);
                queryPending[i] = false;
                final int[] disjoint = new int[1];
                GLES20.glGetIntegerv(GL_GPU_DISJOINT_EXT, disjoint, 0);
                if (disjoint[0] != 0) {
                    continue;
                }
                final float ms = (value[0] & 0xFFFFFFFFL) / 1_000_000f;
                if (stats.owner != this) {
                    continue;
                }
                stats.gpuMs = stats.gpuMs < 0f ? ms : stats.gpuMs * 0.9f + ms * 0.1f;
            }
            GLES20.glGetError();
        }

        private void releaseFrameObjects() {
            glPasses.clear();
            if (framebuffers.length > 0) {
                GLES20.glDeleteFramebuffers(framebuffers.length, framebuffers, 0);
            }
            if (textures.length > 0) {
                GLES20.glDeleteTextures(textures.length, textures, 0);
            }
            framebuffers = new int[0];
            textures = new int[0];
        }

        @Override
        public void release() throws VideoFrameProcessingException {
            super.release();
            if (stats.owner == this) {
                stats.upscaling = false;
            }
            releaseFrameObjects();
            for (int program : programs.values()) {
                GLES20.glDeleteProgram(program);
            }
            programs.clear();
            if (vertexShader != 0) {
                GLES20.glDeleteShader(vertexShader);
                vertexShader = 0;
            }
            if (vertexBuffer != 0) {
                GLES20.glDeleteBuffers(1, new int[]{vertexBuffer}, 0);
                vertexBuffer = 0;
            }
            if (timers) {
                GLES30.glDeleteQueries(queries.length, queries, 0);
                timers = false;
            }
        }
    }
}
