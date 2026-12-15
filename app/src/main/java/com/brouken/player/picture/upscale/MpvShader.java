package com.brouken.player.picture.upscale;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * mpv's user shader format (the "//!" directives), as FSRCNNX and Anime4K are written in: each block
 * of directives and the GLSL after it is one pass. Only what those shaders use is read: HOOK, BIND, SAVE,
 * WIDTH, HEIGHT, WHEN, COMPONENTS and DESC. Plain Java, so it runs in tests on a computer too.
 */
public final class MpvShader {

    private MpvShader() {
    }

    public static final class Pass {
        public String desc = "";
        public final List<String> hooks = new ArrayList<>();
        public final List<String> binds = new ArrayList<>();
        /** Where the result goes; null: it replaces the hooked texture. */
        public String save;
        /** Size expressions (reverse Polish), null for the hooked texture's size. */
        public String width;
        public String height;
        /** Run only when this is not 0; null for always. */
        public String when;
        public int components = 4;
        public String body = "";
    }

    public static final class ParseException extends RuntimeException {
        ParseException(String message) {
            super(message);
        }
    }

    public static List<Pass> parse(String text) {
        final List<Pass> passes = new ArrayList<>();
        Pass pass = null;
        boolean inBody = false;
        StringBuilder body = new StringBuilder();
        for (String raw : text.split("\n", -1)) {
            final String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.startsWith("//!")) {
                if (pass == null || inBody) {
                    if (pass != null) {
                        pass.body = body.toString();
                    }
                    pass = new Pass();
                    passes.add(pass);
                    body = new StringBuilder();
                    inBody = false;
                }
                directive(pass, line.substring(3).trim());
            } else if (pass != null) {
                inBody = true;
                body.append(line).append('\n');
            }
        }
        if (pass != null) {
            pass.body = body.toString();
        }
        return passes;
    }

    private static void directive(Pass pass, String text) {
        final int space = text.indexOf(' ');
        final String name = (space < 0 ? text : text.substring(0, space)).toUpperCase(Locale.ROOT);
        final String value = space < 0 ? "" : text.substring(space + 1).trim();
        switch (name) {
            case "HOOK":
                pass.hooks.add(value);
                break;
            case "BIND":
                pass.binds.add(value);
                break;
            case "SAVE":
                pass.save = value;
                break;
            case "WIDTH":
                pass.width = value;
                break;
            case "HEIGHT":
                pass.height = value;
                break;
            case "WHEN":
                pass.when = value;
                break;
            case "COMPONENTS":
                pass.components = Integer.parseInt(value);
                break;
            case "DESC":
                pass.desc = value;
                break;
            case "OFFSET":
                if (!value.isEmpty() && !"0 0".equals(value.replaceAll("\\s+", " "))) {
                    throw new ParseException("OFFSET is not supported");
                }
                break;
            default:
                // TEXTURE, BUFFER, PARAM, COMPUTE: not in the shaders used here
                throw new ParseException("Unsupported directive //!" + name);
        }
    }

    /**
     * Evaluates mpv's size and condition expressions: numbers, NAME.w / NAME.width / NAME.h /
     * NAME.height, and + - * / > < = ! (not), in reverse Polish notation.
     *
     * @param sizes each texture's {width, height}
     */
    public static float eval(String expression, Map<String, int[]> sizes) {
        final ArrayDeque<Float> stack = new ArrayDeque<>();
        for (String token : expression.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            switch (token) {
                case "+":
                case "-":
                case "*":
                case "/":
                case ">":
                case "<":
                case "=": {
                    if (stack.size() < 2) {
                        throw new ParseException("Bad expression: " + expression);
                    }
                    final float b = stack.pop();
                    final float a = stack.pop();
                    stack.push(apply(token.charAt(0), a, b));
                    break;
                }
                case "!": {
                    if (stack.isEmpty()) {
                        throw new ParseException("Bad expression: " + expression);
                    }
                    stack.push(stack.pop() == 0f ? 1f : 0f);
                    break;
                }
                default:
                    stack.push(operand(token, sizes, expression));
            }
        }
        if (stack.size() != 1) {
            throw new ParseException("Bad expression: " + expression);
        }
        return stack.pop();
    }

    private static float apply(char op, float a, float b) {
        switch (op) {
            case '+':
                return a + b;
            case '-':
                return a - b;
            case '*':
                return a * b;
            case '/':
                return a / b;
            case '>':
                return a > b ? 1f : 0f;
            case '<':
                return a < b ? 1f : 0f;
            default:
                return a == b ? 1f : 0f;
        }
    }

    private static float operand(String token, Map<String, int[]> sizes, String expression) {
        final int dot = token.lastIndexOf('.');
        if (dot > 0) {
            final String field = token.substring(dot + 1);
            final boolean width = "w".equals(field) || "width".equals(field);
            final boolean height = "h".equals(field) || "height".equals(field);
            if (width || height) {
                final int[] size = sizes.get(token.substring(0, dot));
                if (size == null) {
                    throw new ParseException("Unknown texture in " + expression + ": " + token);
                }
                return width ? size[0] : size[1];
            }
        }
        try {
            return Float.parseFloat(token);
        } catch (NumberFormatException e) {
            throw new ParseException("Bad expression: " + expression);
        }
    }
}
