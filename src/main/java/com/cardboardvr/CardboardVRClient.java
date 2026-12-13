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
    // Half-distance between lens centers in normalized screen width (0.205 => total 0.41, ~60mm on a typical phone)
    public static float lensHalfSpacing = 0.205f;

    private static KeyBinding toggleKey;
    private static KeyBinding narrowerKey;
    private static KeyBinding widerKey;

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

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleKey.wasPressed()) {
                enabled = !enabled;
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
        });
    }
}
