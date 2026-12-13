package com.cardboardvr;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

public class CardboardVRClient implements ClientModInitializer {
    public static boolean enabled = true;
    public static float lensHalfSpacing = 0.205f;
    public static float distortionScale = 1.0f;
    public static float stereo3DStrength = 1.0f;

    private static final float[] STEREO_LEVELS = {0.0f, 0.5f, 1.0f, 1.5f};
    private static int stereoIndex = 2;

    private static KeyBinding toggleKey;
    private static KeyBinding narrowerKey;
    private static KeyBinding widerKey;
    private static KeyBinding distortLessKey;
    private static KeyBinding distortMoreKey;
    private static KeyBinding stereo3DKey;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cardboardvr.toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_F8,
                KeyBinding.Category.MISC
        ));
        narrowerKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cardboardvr.narrower",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_F9,
                KeyBinding.Category.MISC
        ));
        widerKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cardboardvr.wider",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_F10,
                KeyBinding.Category.MISC
        ));
        distortLessKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cardboardvr.distort_less",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_LEFT_BRACKET,
                KeyBinding.Category.MISC
        ));
        distortMoreKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cardboardvr.distort_more",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_BRACKET,
                KeyBinding.Category.MISC
        ));
        stereo3DKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cardboardvr.stereo_3d",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_F7,
                KeyBinding.Category.MISC
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleKey.wasPressed()) {
                enabled = !enabled;
                if (!enabled && !client.mouse.isCursorLocked()) {
                    GLFW.glfwSetInputMode(client.getWindow().getHandle(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
                }
                if (client.player != null) {
                    client.player.sendMessage(
                            Text.literal("Cardboard VR: " + (enabled ? "ON" : "OFF")),
                            true
                    );
                }
            }
            while (narrowerKey.wasPressed()) {
                lensHalfSpacing = Math.max(0.12f, lensHalfSpacing - 0.01f);
                if (client.player != null) {
                    client.player.sendMessage(
                            Text.literal(String.format("Lens spacing: %.0f%%", lensHalfSpacing * 200f)),
                            true
                    );
                }
            }
            while (widerKey.wasPressed()) {
                lensHalfSpacing = Math.min(0.28f, lensHalfSpacing + 0.01f);
                if (client.player != null) {
                    client.player.sendMessage(
                            Text.literal(String.format("Lens spacing: %.0f%%", lensHalfSpacing * 200f)),
                            true
                    );
                }
            }
            while (distortLessKey.wasPressed()) {
                distortionScale = Math.max(0.0f, Math.round((distortionScale - 0.1f) * 10f) / 10f);
                if (client.player != null) {
                    client.player.sendMessage(
                            Text.literal(String.format("Distortion: %.0f%%", distortionScale * 100f)),
                            true
                    );
                }
            }
            while (distortMoreKey.wasPressed()) {
                distortionScale = Math.min(2.0f, Math.round((distortionScale + 0.1f) * 10f) / 10f);
                if (client.player != null) {
                    client.player.sendMessage(
                            Text.literal(String.format("Distortion: %.0f%%", distortionScale * 100f)),
                            true
                    );
                }
            }
            while (stereo3DKey.wasPressed()) {
                stereoIndex = (stereoIndex + 1) % STEREO_LEVELS.length;
                stereo3DStrength = STEREO_LEVELS[stereoIndex];
                if (client.player != null) {
                    client.player.sendMessage(
                            Text.literal(stereo3DStrength <= 0.01f
                                    ? "3D Depth: OFF"
                                    : String.format("3D Depth: %.0f%%", stereo3DStrength * 100f)),
                            true
                    );
                }
            }
        });
    }
}
