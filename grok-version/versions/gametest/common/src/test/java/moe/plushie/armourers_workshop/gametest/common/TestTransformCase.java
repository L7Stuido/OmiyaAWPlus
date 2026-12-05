package moe.plushie.armourers_workshop.gametest.common;

import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenTransform3f;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

public class TestTransformCase {

    @Test
    public void testCopyPreservesAllTransformComponents() {
        var original = OpenTransform3f.create(
                new OpenVector3f(2, 3, 4),
                new OpenVector3f(15, 30, 45),
                new OpenVector3f(1, 2, 3),
                new OpenVector3f(4, 5, 6),
                new OpenVector3f(7, 8, 9));
        var copy = original.copy();

        assertNotSame(original, copy);
        assertEquals(original.translate(), copy.translate());
        assertEquals(original.rotation(), copy.rotation());
        assertEquals(original.scale(), copy.scale());
        assertEquals(original.pivot(), copy.pivot());
        assertEquals(original.afterTranslate(), copy.afterTranslate());
        assertSameTransform(original, copy);
    }

    @Test
    public void testCopyOfRotationKeepsUnitScale() {
        var original = OpenTransform3f.createRotationTransform(new OpenVector3f(0, 90, 0));
        var copy = original.copy();

        assertEquals(OpenVector3f.ONE, copy.scale());
        assertSameTransform(original, copy);
    }

    @Test
    public void testCopyPreservesIdentitySingleton() {
        assertSame(OpenTransform3f.IDENTITY, OpenTransform3f.IDENTITY.copy());
    }

    @Test
    public void testPoseSnapshotIsIndependent() {
        var submitted = new OpenPoseStack.Pose();
        submitted.pose().translate(2, 3, 4);
        submitted.setProperties(0x03);
        var snapshot = submitted.copy();

        submitted.pose().translate(10, 20, 30);
        submitted.setProperties(0);

        assertNotSame(submitted, snapshot);
        assertEquals(0x03, snapshot.properties());
        var expected = new OpenPoseStack.Pose();
        expected.pose().translate(2, 3, 4);
        assertEquals(expected.pose(), snapshot.pose());
    }

    private void assertSameTransform(OpenTransform3f original, OpenTransform3f copy) {
        var originalPose = new OpenPoseStack();
        var copiedPose = new OpenPoseStack();
        original.apply(originalPose);
        copy.apply(copiedPose);
        assertEquals(originalPose.last().pose(), copiedPose.last().pose());
        assertEquals(originalPose.last().normal(), copiedPose.last().normal());
        assertEquals(originalPose.last().properties(), copiedPose.last().properties());
    }
}
