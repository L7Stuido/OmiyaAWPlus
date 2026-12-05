package moe.plushie.armourers_workshop.compat.forge.event.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.compat.client.renderer.shader.AbstractSkinShaders;
import moe.plushie.armourers_workshop.compat.forge.AbstractForgeEventBus;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

@Available("[21, 26)")
public class AbstractForgeRegisterShadersEvent {

    public static void init() {
        AbstractForgeEventBus.observer(RegisterShadersEvent.class, event -> {
            try {
                event.registerShader(new ShaderInstance(event.getResourceProvider(), AbstractSkinShaders.location(), DefaultVertexFormat.NEW_ENTITY), AbstractSkinShaders::set);
            } catch (Exception exception) {
                throw new RuntimeException("Failed to register AW skin shader", exception);
            }
        });
    }
}
