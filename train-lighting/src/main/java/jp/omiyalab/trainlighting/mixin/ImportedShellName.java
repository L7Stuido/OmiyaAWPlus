package jp.omiyalab.trainlighting.mixin;

import java.io.File;
import jp.omiyalab.trainlighting.ShellNames;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentImporter;
import moe.plushie.armourers_workshop.core.skin.Skin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=DocumentImporter.class,remap=false)
abstract class ImportedShellName {
    @Inject(method="readSkinFromFile",at=@At("RETURN"))
    private void preserveFileName(File file, CallbackInfoReturnable<Skin> ci) {
        var skin=ci.getReturnValue();
        if (skin!=null && (ShellNames.matches(file.getName()) || ShellNames.matches(skin.customName())))
            skin.parts().forEach(ShellNames::mark);
    }
}
