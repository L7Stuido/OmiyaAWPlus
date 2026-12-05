package moe.plushie.armourers_workshop.gametest.common;

import moe.plushie.armourers_workshop.core.client.other.FloatModelProbe;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class TestFloatProbeMathCase {
    @Test
    public void matchesJomlAtNearAndFarCameraPositions() {
        for (float distance : new float[]{0, 16, 32, 64, -64}) {
            var matrix = new Matrix4f().translation(-distance, 2, -8)
                    .rotateY(0.37f).scale(-0.0625f, -0.0625f, 0.0625f)
                    .translate(7, -3, 5).rotateZ(0.23f);
            var expected = matrix.transform(new Vector4f(8, 4, -12, 1));
            var actual = FloatModelProbe.multiply(matrix.get(new float[16]), new float[]{8, 4, -12, 1});
            assertArrayEquals(new float[]{expected.x, expected.y, expected.z, expected.w}, actual, 1e-5f);
        }
    }

    @Test
    public void retainsPerspectiveWForClipComparison() {
        var projection = new Matrix4f().perspective(1.1f, 16f / 9f, 0.05f, 256f);
        var expected = projection.transform(new Vector4f(3, -2, -17, 1));
        var actual = FloatModelProbe.multiply(projection.get(new float[16]), new float[]{3, -2, -17, 1});
        assertArrayEquals(new float[]{expected.x, expected.y, expected.z, expected.w}, actual, 1e-5f);
        assertNotEquals(1f, actual[3]);
    }
}
