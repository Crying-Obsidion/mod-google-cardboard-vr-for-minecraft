package com.cardboardvr;

import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.texture.GlTexture;
import org.lwjgl.BufferUtils;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

public final class CardboardRenderer {
    private static int program = 0;
    private static int vao = 0;
    private static int fallbackTex = 0;
    private static int texWidth = 0;
    private static int texHeight = 0;
    private static int uScreenTexLoc = -1;
    private static int uDepthTexLoc = -1;
    private static int uResolutionLoc = -1;
    private static int uLensHalfSpacingLoc = -1;
    private static int uDistortionScaleLoc = -1;
    private static int uStereo3DLoc = -1;
    private static int uMouseUVLoc = -1;
    private static int uShowCursorLoc = -1;
    private static boolean failed = false;

    private static final String VERTEX_SHADER = """
            #version 330 core
            out vec2 vUv;
            void main() {
                vec2 pos = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                vUv = pos;
                gl_Position = vec4(pos * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 330 core
            in vec2 vUv;
            out vec4 fragColor;

            uniform sampler2D u_ScreenTex;
            uniform sampler2D u_DepthTex;
            uniform vec2 u_Resolution;
            uniform float u_LensHalfSpacing;
            uniform float u_DistortionScale;
            uniform float u_Stereo3D;
            uniform vec2 u_MouseUV;
            uniform float u_ShowCursor;

            const float LENS_K1 = 0.32;
            const float LENS_K2 = 0.18;
            const float EYE_ZOOM = 1.32;
            const float BASE_EYE_SHIFT = 0.012;
            const float CHROMA_OFFSET = 0.003;
            const float VIGNETTE_STRENGTH = 0.28;

            float sdGear(vec2 p, float outerR, float innerR, float holeR) {
                float r = length(p);
                float a = atan(p.y, p.x);
                float teeth = cos(a * 8.0);
                float toothProfile = smoothstep(-0.25, 0.25, teeth);
                float bodyR = mix(innerR, outerR, toothProfile);
                return max(r - bodyR, holeR - r);
            }

            float sdTriangle(vec2 p, vec2 p0, vec2 p1, vec2 p2) {
                vec2 e0 = p1 - p0, e1 = p2 - p1, e2 = p0 - p2;
                vec2 v0 = p - p0, v1 = p - p1, v2 = p - p2;
                vec2 pq0 = v0 - e0 * clamp(dot(v0, e0) / dot(e0, e0), 0.0, 1.0);
                vec2 pq1 = v1 - e1 * clamp(dot(v1, e1) / dot(e1, e1), 0.0, 1.0);
                vec2 pq2 = v2 - e2 * clamp(dot(v2, e2) / dot(e2, e2), 0.0, 1.0);
                float s = sign(e0.x * e2.y - e0.y * e2.x);
                vec2 d = min(min(vec2(dot(pq0, pq0), s * (v0.x * e0.y - v0.y * e0.x)),
                                 vec2(dot(pq1, pq1), s * (v1.x * e1.y - v1.y * e1.x))),
                                 vec2(dot(pq2, pq2), s * (v2.x * e2.y - v2.y * e2.x)));
                return -sqrt(d.x) * sign(d.y);
            }

            vec3 drawCursor(vec3 col, vec2 uvCoord, float aspect) {
                vec2 d = (uvCoord - u_MouseUV) * vec2(aspect, 1.0);
                // Arrow pointer with tip at (0, 0)
                float dBody = sdTriangle(d, vec2(0.0, 0.0), vec2(0.0, -0.032), vec2(0.022, -0.022));
                float dNotch = sdTriangle(d, vec2(0.0, -0.024), vec2(0.008, -0.024), vec2(0.004, -0.018));
                float dist = max(dBody, -dNotch);

                float fill = 1.0 - smoothstep(0.0, 0.0018, dist);
                float outline = 1.0 - smoothstep(0.0018, 0.0040, dist);
                col = mix(col, vec3(0.05), outline);
                col = mix(col, vec3(1.0), fill);
                return col;
            }

            float linearizeDepth(float d) {
                float z = d * 2.0 - 1.0;
                float near = 0.05;
                float far = 256.0;
                return (2.0 * near * far) / max(far + near - z * (far - near), 0.0001);
            }

            vec2 computeStereoUV(vec2 baseUV, float eyeSign) {
                if (u_Stereo3D <= 0.001) {
                    return baseUV + vec2(eyeSign * BASE_EYE_SHIFT, 0.0);
                }

                float maxShift = 0.022 * u_Stereo3D;
                float d0 = texture(u_DepthTex, clamp(baseUV, 0.001, 0.999)).r;
                float d1 = texture(u_DepthTex, clamp(baseUV - vec2(eyeSign * maxShift * 0.45, 0.0), 0.001, 0.999)).r;
                float d2 = texture(u_DepthTex, clamp(baseUV - vec2(eyeSign * maxShift * 0.90, 0.0), 0.001, 0.999)).r;
                float minD = min(d0, min(d1, d2));

                float linZ = linearizeDepth(minD);
                float convergenceZ = 6.0;
                float disparity = clamp((1.0 / max(linZ, 0.35) - 1.0 / convergenceZ) * 0.018 * u_Stereo3D, -0.018, 0.024);

                return baseUV + vec2(eyeSign * (BASE_EYE_SHIFT - disparity), 0.0);
            }

            void main() {
                vec2 uv = vUv;
                float aspect = u_Resolution.x / max(u_Resolution.y, 1.0);

                float isRight = step(0.5, uv.x);
                float eyeSign = mix(-1.0, 1.0, isRight);

                vec2 eyeCenter = vec2(mix(0.5 - u_LensHalfSpacing, 0.5 + u_LensHalfSpacing, isRight), 0.5);
                vec2 pScreen = (uv - eyeCenter) * vec2(aspect, 1.0);
                float rScreen = length(pScreen);

                vec2 p = (uv - eyeCenter) * vec2(4.0, 2.0);
                float eyeAspect = (u_Resolution.x * 0.5) / max(u_Resolution.y, 1.0);
                vec2 pAspect = vec2(p.x * eyeAspect, p.y);
                float r2 = dot(pAspect, pAspect);

                float distort = 1.0 + (LENS_K1 * r2 + LENS_K2 * r2 * r2) * u_DistortionScale;
                vec2 pDistorted = (p * distort) / EYE_ZOOM;

                vec2 baseUV = pDistorted * 0.5 + 0.5;
                vec2 sampleUV = computeStereoUV(baseUV, eyeSign);

                float lensRadius = 0.535;
                float circleMask = 1.0 - smoothstep(lensRadius - 0.012, lensRadius + 0.004, rScreen);
                float bridgeMask = smoothstep(0.004, 0.012, abs(uv.x - 0.5));
                float boundsMask = smoothstep(0.0, 0.006, sampleUV.x) *
                                   smoothstep(1.0, 0.994, sampleUV.x) *
                                   smoothstep(0.0, 0.006, sampleUV.y) *
                                   smoothstep(1.0, 0.994, sampleUV.y);
                float lensMask = circleMask * bridgeMask * boundsMask;

                vec3 color = vec3(0.0);
                if (lensMask > 0.001) {
                    vec2 chromaVec = p * CHROMA_OFFSET * r2 * u_DistortionScale;
                    float r = texture(u_ScreenTex, clamp(sampleUV + chromaVec, 0.001, 0.999)).r;
                    float g = texture(u_ScreenTex, clamp(sampleUV, 0.001, 0.999)).g;
                    float b = texture(u_ScreenTex, clamp(sampleUV - chromaVec, 0.001, 0.999)).b;
                    color = vec3(r, g, b);

                    if (u_ShowCursor > 0.5) {
                        color = drawCursor(color, sampleUV, aspect);
                    }

                    float vig = 1.0 - VIGNETTE_STRENGTH * smoothstep(0.32, 0.53, rScreen);
                    color *= vig * lensMask;
                }

                float pxX = 1.0 / max(u_Resolution.x, 1.0);
                float centerDist = abs(uv.x - 0.5);
                float lineHalfWidth = max(pxX * 1.5, 0.0018);
                float lineMask = 1.0 - smoothstep(lineHalfWidth - pxX, lineHalfWidth + pxX, centerDist);
                float lineYMask = smoothstep(0.100, 0.110, uv.y) * smoothstep(0.95, 0.94, uv.y);
                color = mix(color, vec3(0.94), lineMask * lineYMask);

                vec2 gearPos = (uv - vec2(0.5, 0.055)) * vec2(aspect, 1.0);
                float dGear = sdGear(gearPos, 0.028, 0.020, 0.0085);
                float pxY = 1.0 / max(u_Resolution.y, 1.0);
                float gearMask = 1.0 - smoothstep(-pxY * 1.5, pxY * 1.5, dGear);
                color = mix(color, vec3(0.95), gearMask);

                fragColor = vec4(color, 1.0);
            }
            """;

    private CardboardRenderer() {}

    private static void init() {
        int vs = compileShader(GL20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        if (vs == 0 || fs == 0) {
            failed = true;
            return;
        }

        program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vs);
        GL20.glAttachShader(program, fs);
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            System.err.println("[CardboardVR] Program link error: " + GL20.glGetProgramInfoLog(program));
            failed = true;
            return;
        }
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);

        uScreenTexLoc = GL20.glGetUniformLocation(program, "u_ScreenTex");
        uDepthTexLoc = GL20.glGetUniformLocation(program, "u_DepthTex");
        uResolutionLoc = GL20.glGetUniformLocation(program, "u_Resolution");
        uLensHalfSpacingLoc = GL20.glGetUniformLocation(program, "u_LensHalfSpacing");
        uDistortionScaleLoc = GL20.glGetUniformLocation(program, "u_DistortionScale");
        uStereo3DLoc = GL20.glGetUniformLocation(program, "u_Stereo3D");
        uMouseUVLoc = GL20.glGetUniformLocation(program, "u_MouseUV");
        uShowCursorLoc = GL20.glGetUniformLocation(program, "u_ShowCursor");
        vao = GL30.glGenVertexArrays();
    }

    private static int compileShader(int type, String src) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, src);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            System.err.println("[CardboardVR] Shader compile error: " + GL20.glGetShaderInfoLog(shader));
            GL20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }

    private static void ensureFallbackTexture(int width, int height) {
        if (fallbackTex != 0 && texWidth == width && texHeight == height) {
            return;
        }
        if (fallbackTex == 0) {
            fallbackTex = GL11.glGenTextures();
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, fallbackTex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        texWidth = width;
        texHeight = height;
    }

    public static void apply(int w, int h) {
        if (failed || w <= 0 || h <= 0) return;
        if (program == 0) {
            init();
            if (failed) return;
        }

        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        IntBuffer prevViewport = BufferUtils.createIntBuffer(4);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int prevTex1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevSampler1 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);

        boolean depthWasEnabled = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean blendWasEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean cullWasEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean scissorWasEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean stencilWasEnabled = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);

        ByteBuffer prevColorMask = BufferUtils.createByteBuffer(4);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, prevColorMask);

        int srcColorId = 0;
        int srcDepthId = 0;
        boolean inWorldNoGui = false;
        boolean showCursor = false;
        float mouseU = 0.5f;
        float mouseV = 0.5f;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            inWorldNoGui = (client.world != null && client.currentScreen == null);
            if (!client.mouse.isCursorLocked()) {
                showCursor = true;
                double winW = Math.max(client.getWindow().getWidth(), 1);
                double winH = Math.max(client.getWindow().getHeight(), 1);
                mouseU = (float) (client.mouse.getX() / winW);
                mouseV = (float) (1.0 - client.mouse.getY() / winH);
                GLFW.glfwSetInputMode(client.getWindow().getHandle(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_HIDDEN);
            }

            Framebuffer fb = client.getFramebuffer();
            if (fb != null) {
                GpuTexture colorTex = fb.getColorAttachment();
                if (colorTex instanceof GlTexture glColor) {
                    srcColorId = glColor.getGlId();
                }
                GpuTexture depthTex = fb.getDepthAttachment();
                if (depthTex instanceof GlTexture glDepth) {
                    srcDepthId = glDepth.getGlId();
                }
            }
        }

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GL11.glViewport(0, 0, w, h);

        int prevMinFilter = GL11.GL_LINEAR;
        int prevMagFilter = GL11.GL_LINEAR;

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL33.glBindSampler(0, 0);
        if (srcColorId != 0) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcColorId);
            prevMinFilter = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
            prevMagFilter = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        } else {
            ensureFallbackTexture(w, h);
            GL11.glReadBuffer(GL11.GL_BACK);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, fallbackTex);
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
        }

        float activeStereo3D = (inWorldNoGui && srcDepthId != 0) ? CardboardVRClient.stereo3DStrength : 0.0f;
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL33.glBindSampler(1, 0);
        if (srcDepthId != 0) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcDepthId);
        }

        if (depthWasEnabled) GL11.glDisable(GL11.GL_DEPTH_TEST);
        if (blendWasEnabled) GL11.glDisable(GL11.GL_BLEND);
        if (cullWasEnabled) GL11.glDisable(GL11.GL_CULL_FACE);
        if (scissorWasEnabled) GL11.glDisable(GL11.GL_SCISSOR_TEST);
        if (stencilWasEnabled) GL11.glDisable(GL11.GL_STENCIL_TEST);
        GL11.glColorMask(true, true, true, true);

        GL20.glUseProgram(program);
        GL20.glUniform1i(uScreenTexLoc, 0);
        GL20.glUniform1i(uDepthTexLoc, 1);
        GL20.glUniform2f(uResolutionLoc, (float) w, (float) h);
        GL20.glUniform1f(uLensHalfSpacingLoc, CardboardVRClient.lensHalfSpacing);
        GL20.glUniform1f(uDistortionScaleLoc, CardboardVRClient.distortionScale);
        GL20.glUniform1f(uStereo3DLoc, activeStereo3D);
        GL20.glUniform2f(uMouseUVLoc, mouseU, mouseV);
        GL20.glUniform1f(uShowCursorLoc, showCursor ? 1.0f : 0.0f);

        GL30.glBindVertexArray(vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

        if (srcColorId != 0) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcColorId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, prevMinFilter);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, prevMagFilter);
        }

        GL30.glBindVertexArray(prevVao);
        GL20.glUseProgram(prevProgram);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL33.glBindSampler(1, prevSampler1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex1);

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL33.glBindSampler(0, prevSampler0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex0);

        GL13.glActiveTexture(prevActiveTex);

        GL11.glColorMask(prevColorMask.get(0) != 0, prevColorMask.get(1) != 0,
                prevColorMask.get(2) != 0, prevColorMask.get(3) != 0);

        if (depthWasEnabled) GL11.glEnable(GL11.GL_DEPTH_TEST);
        if (blendWasEnabled) GL11.glEnable(GL11.GL_BLEND);
        if (cullWasEnabled) GL11.glEnable(GL11.GL_CULL_FACE);
        if (scissorWasEnabled) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        if (stencilWasEnabled) GL11.glEnable(GL11.GL_STENCIL_TEST);

        GL11.glViewport(prevViewport.get(0), prevViewport.get(1), prevViewport.get(2), prevViewport.get(3));
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
    }
}
