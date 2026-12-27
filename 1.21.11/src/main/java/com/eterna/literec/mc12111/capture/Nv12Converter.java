package com.eterna.literec.mc12111.capture;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * RGB -> NV12 (BT.709, limited range) on the GPU.
 * The NV12 image is packed into an RGBA8 target of (width/4) x (height*3/2),
 * so the readback is 1.5 bytes per pixel instead of 4 and FFmpeg does no colour conversion.
 * Width must be a multiple of 4, height a multiple of 2.
 */
public final class Nv12Converter {
    public static final String VERTEX =
            "#version 150\n"
            + "void main() {\n"
            + "    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);\n"
            + "    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);\n"
            + "}\n";

    // Output is read back as GL_BGRA, hence the final .bgra swizzle.
    public static final String FRAGMENT =
            "#version 150\n"
            + "uniform sampler2D uSrc;\n"
            + "uniform int uHeight;\n"
            + "uniform int uFlipBase;\n"
            + "out vec4 fragColor;\n"
            + "vec3 px(int x, int y) {\n"
            + "    return texelFetch(uSrc, ivec2(x, uFlipBase < 0 ? y : uFlipBase - y), 0).rgb;\n"
            + "}\n"
            + "float luma(vec3 c) {\n"
            + "    return dot(c, vec3(0.182586, 0.614231, 0.062007)) + 0.062745;\n"
            + "}\n"
            + "void main() {\n"
            + "    ivec2 p = ivec2(gl_FragCoord.xy);\n"
            + "    int x = p.x * 4;\n"
            + "    vec4 v;\n"
            + "    if (p.y < uHeight) {\n"
            + "        v = vec4(luma(px(x, p.y)), luma(px(x + 1, p.y)), luma(px(x + 2, p.y)), luma(px(x + 3, p.y)));\n"
            + "    } else {\n"
            + "        int y = (p.y - uHeight) * 2;\n"
            + "        vec3 a = (px(x, y) + px(x + 1, y) + px(x, y + 1) + px(x + 1, y + 1)) * 0.25;\n"
            + "        vec3 b = (px(x + 2, y) + px(x + 3, y) + px(x + 2, y + 1) + px(x + 3, y + 1)) * 0.25;\n"
            + "        vec3 cu = vec3(-0.100644, -0.338572, 0.439216);\n"
            + "        vec3 cv = vec3(0.439216, -0.398942, -0.040274);\n"
            + "        v = vec4(dot(a, cu), dot(a, cv), dot(b, cu), dot(b, cv)) + 0.501961;\n"
            + "    }\n"
            + "    fragColor = v.bgra;\n"
            + "}\n";

    private int program;
    private int vao;
    private int heightLoc;
    private int flipLoc;
    private boolean broken;

    /** Compiles the program on first use. Returns false if the driver rejects it (caller falls back to BGRA). */
    public boolean ensure() {
        if (program != 0) return true;
        if (broken) return false;
        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int vs = compile(GL20.GL_VERTEX_SHADER, VERTEX);
        int fs = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        int p = 0;
        if (vs != 0 && fs != 0) {
            p = GL20.glCreateProgram();
            GL20.glAttachShader(p, vs);
            GL20.glAttachShader(p, fs);
            GL30.glBindFragDataLocation(p, 0, "fragColor");
            GL20.glLinkProgram(p);
            if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                GL20.glDeleteProgram(p);
                p = 0;
            }
        }
        if (vs != 0) GL20.glDeleteShader(vs);
        if (fs != 0) GL20.glDeleteShader(fs);
        if (p == 0) {
            broken = true;
            return false;
        }
        program = p;
        vao = GL30.glGenVertexArrays();
        heightLoc = GL20.glGetUniformLocation(p, "uHeight");
        flipLoc = GL20.glGetUniformLocation(p, "uFlipBase");
        GL20.glUseProgram(p);
        GL20.glUniform1i(GL20.glGetUniformLocation(p, "uSrc"), 0);
        GL20.glUseProgram(prevProgram);
        return true;
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            GL20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }

    /**
     * Draws into the currently bound draw framebuffer. All touched GL state is restored,
     * which keeps Minecraft's cached GlStateManager values valid.
     *
     * @param flipBase -1 to sample rows as-is, otherwise the source row that becomes output row 0.
     */
    public void draw(int sourceTexture, int width, int height, int flipBase, int[] viewport) {
        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        if (blend) GL11.glDisable(GL11.GL_BLEND);
        if (depth) GL11.glDisable(GL11.GL_DEPTH_TEST);
        if (cull) GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glColorMask(true, true, true, true);

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, sourceTexture);
        GL11.glViewport(0, 0, width / 4, height * 3 / 2);
        GL20.glUseProgram(program);
        GL20.glUniform1i(heightLoc, height);
        GL20.glUniform1i(flipLoc, flipBase);
        GL30.glBindVertexArray(vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

        GL30.glBindVertexArray(prevVao);
        GL20.glUseProgram(prevProgram);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        GL13.glActiveTexture(prevActive);
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        if (blend) GL11.glEnable(GL11.GL_BLEND);
        if (depth) GL11.glEnable(GL11.GL_DEPTH_TEST);
        if (cull) GL11.glEnable(GL11.GL_CULL_FACE);
    }
}
