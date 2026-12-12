package com.brouken.player.picture;

import android.content.Context;
import android.opengl.GLES20;

import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.GlProgram;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BaseGlShaderProgram;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;

import java.util.Locale;

/**
 * Picture adjustments (Just+ Player has the same): brightness, contrast, saturation, gamma, warmth,
 * shadows and sharpness, by hand or from the presets Vivid, Cinema, Bright and Night. One GL pass over
 * each frame (Media3's video effects), for SDR video only: HDR and Dolby Vision play as they are.
 *
 * <p>Each value is -50 to 50, 0 meaning as it is.
 */
public final class PictureAdjustments {

    public static final String[] NAMES = {"brightness", "contrast", "saturation", "gamma", "warmth", "shadows", "sharpness"};
    public static final String[] PRESETS = {"off", "vivid", "cinema", "bright", "night"};
    private static final int[][] PRESET_VALUES = {
            {0, 0, 0, 0, 0, 0, 0},
            {2, 14, 28, 0, 0, 4, 10},
            {-4, 8, -8, 6, 14, 0, 0},
            {14, 0, 6, -12, 0, 18, 6},
            {-18, -10, -6, 4, 28, 10, 0},
    };

    private PictureAdjustments() {
    }

    /** A preset's values; null for an unknown name. */
    public static int[] preset(String name) {
        for (int i = 0; i < PRESETS.length; i++) {
            if (PRESETS[i].equals(name)) {
                return PRESET_VALUES[i].clone();
            }
        }
        return null;
    }

    public static boolean neutral(int[] values) {
        for (int value : values) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }

    public static int[] parse(String text) {
        final int[] values = new int[NAMES.length];
        final String[] parts = text == null ? new String[0] : text.split(",");
        for (int i = 0; i < Math.min(values.length, parts.length); i++) {
            try {
                values[i] = Math.max(-50, Math.min(50, Integer.parseInt(parts[i].trim())));
            } catch (NumberFormatException ignored) {
            }
        }
        return values;
    }

    public static String format(int[] values) {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(values[i]);
        }
        return text.toString();
    }

    /** The effect for these values (a copy: later changes need a new effect). */
    public static GlEffect effect(int[] values) {
        final float[] uniforms = uniforms(values);
        return (context, useHdr) -> new Program(useHdr, uniforms);
    }

    /** -50..50 to the shader's ranges. */
    private static float[] uniforms(int[] v) {
        final float brightness = v[0] / 50f * 0.18f;                 // added, of full scale
        final float contrast = 1f + v[1] / 50f * 0.45f;              // around mid-grey
        final float saturation = 1f + v[2] / 50f * 0.8f;
        final float gamma = (float) Math.pow(2.0, v[3] / 50.0 * 0.6); // exponent: >1 darker mid-tones
        final float warmth = v[4] / 50f;
        final float shadows = v[5] / 50f;
        final float sharpness = Math.max(0f, v[6] / 50f * 1.6f);     // only sharper (negative: none)
        return new float[]{brightness, contrast, saturation, gamma, warmth, shadows, sharpness};
    }

    private static final String VERTEX = ""
            + "attribute vec4 aFramePosition;\n"
            + "varying vec2 vTexSamplingCoord;\n"
            + "void main() {\n"
            + "  gl_Position = aFramePosition;\n"
            + "  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);\n"
            + "}\n";

    private static final String FRAGMENT = ""
            + "precision mediump float;\n"
            + "uniform sampler2D uTexSampler;\n"
            + "uniform vec2 uTexel;\n"
            + "uniform float uBrightness;\n"
            + "uniform float uContrast;\n"
            + "uniform float uSaturation;\n"
            + "uniform float uGamma;\n"
            + "uniform float uWarmth;\n"
            + "uniform float uShadows;\n"
            + "uniform float uSharpness;\n"
            + "varying vec2 vTexSamplingCoord;\n"
            + "const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);\n"
            + "void main() {\n"
            + "  vec2 uv = vTexSamplingCoord;\n"
            + "  vec4 source = texture2D(uTexSampler, uv);\n"
            + "  vec3 c = source.rgb;\n"
            // sharpness: the difference from the four neighbours, added back (unsharp mask)
            + "  if (uSharpness > 0.0) {\n"
            + "    vec3 around = (texture2D(uTexSampler, uv + vec2(uTexel.x, 0.0)).rgb\n"
            + "        + texture2D(uTexSampler, uv - vec2(uTexel.x, 0.0)).rgb\n"
            + "        + texture2D(uTexSampler, uv + vec2(0.0, uTexel.y)).rgb\n"
            + "        + texture2D(uTexSampler, uv - vec2(0.0, uTexel.y)).rgb) * 0.25;\n"
            + "    c = c + (c - around) * uSharpness;\n"
            + "  }\n"
            // shadows: the dark end lifted (or deepened), the bright end left alone
            + "  float l = dot(clamp(c, 0.0, 1.0), LUMA);\n"
            + "  c += uShadows * 0.22 * (1.0 - smoothstep(0.0, 0.55, l)) * (1.0 - l);\n"
            + "  c = (c - 0.5) * uContrast + 0.5 + uBrightness;\n"
            + "  c = pow(clamp(c, 0.0, 1.0), vec3(uGamma));\n"
            + "  float grey = dot(c, LUMA);\n"
            + "  c = mix(vec3(grey), c, uSaturation);\n"
            // warmth: towards amber (or blue), as a white balance
            + "  c *= vec3(1.0 + 0.09 * uWarmth, 1.0 + 0.015 * uWarmth, 1.0 - 0.11 * uWarmth);\n"
            + "  gl_FragColor = vec4(clamp(c, 0.0, 1.0), source.a);\n"
            + "}\n";

    private static final class Program extends BaseGlShaderProgram {
        private final GlProgram program;

        Program(boolean useHdr, float[] values) throws VideoFrameProcessingException {
            super(/* useHighPrecisionColorComponents= */ useHdr, /* texturePoolCapacity= */ 1);
            try {
                program = new GlProgram(VERTEX, FRAGMENT);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE);
            program.setFloatUniform("uBrightness", values[0]);
            program.setFloatUniform("uContrast", values[1]);
            program.setFloatUniform("uSaturation", values[2]);
            program.setFloatUniform("uGamma", values[3]);
            program.setFloatUniform("uWarmth", values[4]);
            program.setFloatUniform("uShadows", values[5]);
            program.setFloatUniform("uSharpness", values[6]);
        }

        @Override
        public Size configure(int inputWidth, int inputHeight) {
            program.setFloatsUniform("uTexel", new float[]{1f / Math.max(1, inputWidth), 1f / Math.max(1, inputHeight)});
            return new Size(inputWidth, inputHeight);
        }

        @Override
        public void drawFrame(int inputTexId, long presentationTimeUs) throws VideoFrameProcessingException {
            try {
                program.use();
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0);
                program.bindAttributesAndUniforms();
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first= */ 0, /* count= */ 4);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e, presentationTimeUs);
            }
        }

        @Override
        public void release() throws VideoFrameProcessingException {
            super.release();
            try {
                program.delete();
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
        }
    }

    /** "+12", "0", "-8". */
    public static String valueText(int value) {
        return value > 0 ? String.format(Locale.ROOT, "+%d", value) : String.valueOf(value);
    }
}
