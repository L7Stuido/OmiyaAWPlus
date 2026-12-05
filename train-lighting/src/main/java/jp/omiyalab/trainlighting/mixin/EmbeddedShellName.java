package jp.omiyalab.trainlighting.mixin;

import java.util.List;
import jp.omiyalab.trainlighting.ShellNames;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentExporter;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=SkinDocumentExporter.class,remap=false)
abstract class EmbeddedShellName {
    @Inject(method="loadSkinParts",at=@At("RETURN"),cancellable=true)
    private void preserveName(Skin skin, SkinDocumentNode node, CallbackInfoReturnable<List<SkinPart>> ci) {
        if (ci.getReturnValue()!=null && ShellNames.matches(skin.customName()))
            ci.setReturnValue(ShellNames.embeddedParts(skin));
    }
}
