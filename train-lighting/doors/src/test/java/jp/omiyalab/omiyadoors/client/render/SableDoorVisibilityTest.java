package jp.omiyalab.omiyadoors.client.render;

import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import java.util.UUID;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SableDoorVisibilityTest {
    // A plot in storage space, with a door at the far end of a 161-block vehicle.
    private static final int X = 28_000_000, Y = 64, Z = -28_000_000;
    private final BoundingBox3i plot = new BoundingBox3i(X, Y, Z, X + 160, Y + 2, Z);
    private final SableDoorVisibility visibility = new SableDoorVisibility();
    private final Body body = new Body();

    private static Frustum camera(float yaw) {
        var view = new Matrix4f().rotationY(yaw);
        var projection = new Matrix4f().perspective((float) Math.toRadians(70), 1.5F, 0.1F, 512F);
        var frustum = new Frustum(view, projection);
        frustum.prepare(0, 0, 0);
        return frustum;
    }

    @Test
    void offscreenDistantAnchorKeepsRenderingWhileOtherEndOfBodyIsInView() {
        Frustum camera = camera(0);
        body.pose.position().set(0, 0, -8);
        assertFalse(camera.isVisible(new AABB(160, 0, -8, 161, 1, -7)));
        assertTrue(visibility.isVisible(camera, body, plot));
        assertTrue(visibility.isVisible(camera, body, plot));
        assertEquals(1, body.poseReads);
        assertFalse(visibility.isVisible(camera((float) Math.PI), body, plot));
    }

    @Test
    void rotatingAndMovingBodyIsRecullableEvenWithSameCameraObject() {
        Frustum camera = camera(0);
        body.pose.position().set(0, 0, 15);
        assertFalse(visibility.isVisible(camera, body, plot));
        visibility.clear();
        body.pose.orientation().rotationY(Math.PI / 2);
        assertTrue(visibility.isVisible(camera, body, plot));
        visibility.clear();
        body.pose.position().set(0, 0, 250);
        assertFalse(visibility.isVisible(camera, body, plot));
    }

    @Test
    void singleBlockBodyIncludesTheOuterFaceAndUsesWorldCameraCoordinates() {
        Frustum camera = camera(0);
        camera.prepare(100, 32, -100);
        var single = new BoundingBox3i(X, Y, Z, X, Y, Z);
        body.pose.position().set(99.5, 31.5, -100.95);
        assertTrue(visibility.isVisible(camera, body, single));
        visibility.clear();
        body.pose.position().add(0, 0, 2);
        assertFalse(visibility.isVisible(camera, body, single));
    }

    @Test
    void unavailablePlotOrCameraDoesNotHideDoorDuringFirstFrame() {
        Frustum camera = camera(0);
        assertTrue(visibility.isVisible(null, body, plot));
        assertTrue(visibility.isVisible(camera, body, BoundingBox3i.EMPTY));
        assertTrue(visibility.isVisible(camera, body, new BoundingBox3i().setUnchecked(BoundingBox3i.EMPTY)));
        assertTrue(visibility.isVisible(camera, body, null));
        assertEquals(0, body.poseReads);
    }

    private static final class Body implements ClientSubLevelAccess {
        final Pose3d pose = new Pose3d();
        int poseReads;

        Body() { pose.rotationPoint().set(X, Y, Z); }
        @Override public Pose3dc renderPose() { poseReads++; return pose; }
        // Only the actual rendered pose belongs in this calculation.
        @Override public Pose3dc renderPose(float partialTick) { throw new AssertionError(); }
        @Override public Pose3dc logicalPose() { throw new AssertionError(); }
        @Override public Pose3dc lastPose() { throw new AssertionError(); }
        @Override public BoundingBox3dc boundingBox() { throw new AssertionError(); }
        @Override public UUID getUniqueId() { throw new AssertionError(); }
        @Override public String getName() { throw new AssertionError(); }
    }
}
