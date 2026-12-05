package moe.plushie.armourers_workshop.core.client.texture;

import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryVertex;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import moe.plushie.armourers_workshop.core.skin.texture.SkinTextureData;
import moe.plushie.armourers_workshop.core.skin.texture.SkinTexturePos;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.BitSet;
import java.util.List;

/** Identifies faces that can use cutout depth even when their atlas also contains glass. */
final class TextureAlphaMask {
    private final int width;
    private final int height;
    private final BitSet partial;
    private final BitSet opaque;
    private boolean layersPrepared;
    private Layers layers;

    private TextureAlphaMask(int width, int height, BitSet partial, BitSet opaque) {
        this.width = width;
        this.height = height;
        this.partial = partial;
        this.opaque = opaque;
    }

    static TextureAlphaMask read(SkinTextureData data) {
        // Linear filtering, moving frames and explicit blending without partial texels
        // must retain the original material.
        if (!data.properties().isTranslucent() || data.properties().isBlurFilter() || data.animation().frameCount() > 1) {
            return null;
        }
        try (var input = new ByteArrayInputStream(data.bytes())) {
            var image = ImageIO.read(input);
            if (image == null || !image.getColorModel().hasAlpha()) return null;
            int width = image.getWidth(), height = image.getHeight();
            var partial = new BitSet();
            var opaque = new BitSet();
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                image.getRGB(0, y, width, 1, row, 0, width);
                for (int x = 0; x < width; x++) {
                    int alpha = row[x] >>> 24;
                    if (alpha > 0 && alpha < 255) partial.set(y * width + x);
                    if (alpha == 255) opaque.set(y * width + x);
                }
            }
            return partial.isEmpty() ? null : new TextureAlphaMask(width, height, partial, opaque);
        } catch (IOException ignored) {
            return null;
        }
    }

    boolean intersects(SkinTexturePos pos, List<? extends SkinGeometryVertex> vertices, boolean opaquePixels) {
        var mask = opaquePixels ? opaque : partial;
        if (mask.isEmpty()) return false;
        double uMin = Double.POSITIVE_INFINITY, vMin = Double.POSITIVE_INFINITY;
        double uMax = Double.NEGATIVE_INFINITY, vMax = Double.NEGATIVE_INFINITY;
        for (var vertex : vertices) {
            // A paint scheme may relocate UVs to another part of the image.
            if (vertex.color().paintType() != SkinPaintTypes.NORMAL) return true;
            var uv = vertex.textureCoords();
            double u = (double) uv.x() / pos.totalWidth() * width;
            double v = (double) uv.y() / pos.totalHeight() * height;
            uMin = Math.min(uMin, u);
            uMax = Math.max(uMax, u);
            vMin = Math.min(vMin, v);
            vMax = Math.max(vMax, v);
        }
        // Wrapped/clamped UVs outside the image keep the original render type.
        if (!(uMin >= 0 && uMax <= width && vMin >= 0 && vMax <= height) ||
                uMin >= width || vMin >= height) return true;
        int left = (int) uMin, top = (int) vMin;
        int right = Math.max(left + 1, (int) Math.ceil(uMax));
        int bottom = Math.max(top + 1, (int) Math.ceil(vMax));
        for (int y = top; y < bottom; y++) {
            int next = mask.nextSetBit(y * width + left);
            if (next < 0) return false;
            if (next < y * width + right) return true;
        }
        return false;
    }

    record Layers(SkinTextureData solid, SkinTextureData blended) {}

    /** Complementary albedos let a single mixed face write depth only on its fully opaque texels. */
    synchronized Layers layers(SkinTextureData source) {
        if (!layersPrepared) {
            try (var input = new ByteArrayInputStream(source.bytes())) {
                var image = ImageIO.read(input);
                if (image != null) {
                    var solid = filtered(source, image, true);
                    var blended = filtered(source, image, false);
                    layers = new Layers(solid, blended);
                }
                layersPrepared = true;
            } catch (IOException ignored) {
                layersPrepared = true;
            }
        }
        return layers;
    }

    private SkinTextureData filtered(SkinTextureData source, BufferedImage image, boolean solid) throws IOException {
        var filtered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                if (solid != (row[x] >>> 24 == 255)) row[x] &= 0x00ffffff;
            }
            filtered.setRGB(0, y, width, 1, row, 0, width);
        }
        var bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(filtered, "png", bytes)) throw new IOException("No PNG encoder");
        var properties = source.properties().copy();
        properties.setTranslucent(!solid);
        var result = new SkinTextureData(source.name(), source.width(), source.height(), source.animation(), properties);
        result.load(new ByteArrayInputStream(bytes.toByteArray()));
        result.setVariants(source.variants());
        return result;
    }
}
