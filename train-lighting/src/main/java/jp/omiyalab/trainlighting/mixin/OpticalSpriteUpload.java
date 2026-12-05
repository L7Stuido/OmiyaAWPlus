package jp.omiyalab.trainlighting.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import jp.omiyalab.trainlighting.OpticalSpriteFrame;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SpriteContents.class)
abstract class OpticalSpriteUpload implements OpticalSpriteFrame {
    @Shadow public abstract NativeImage getOriginalImage();
    @Unique private NativeImage omiya$currentImage;
    @Unique private int omiya$sourceX;
    @Unique private int omiya$sourceY;
    @Unique private long omiya$uploadVersion;

    @Inject(method = "upload", at = @At("RETURN"))
    private void omiya$rememberTile(int atlasX, int atlasY, int sourceX, int sourceY, NativeImage[] images, CallbackInfo ci) {
        omiya$currentImage = images[0];
        omiya$sourceX = sourceX;
        omiya$sourceY = sourceY;
        ++omiya$uploadVersion;
    }

    @Override
    public long omiya$uploadVersion() { return omiya$uploadVersion; }

    @Override
    public int omiya$currentPixel(int x, int y) {
        if (omiya$currentImage == null) return getOriginalImage().getPixelRGBA(x, y);
        return omiya$currentImage.getPixelRGBA(omiya$sourceX + x, omiya$sourceY + y);
    }
}
