package moe.plushie.armourers_workshop.core.client.other;

import moe.plushie.armourers_workshop.core.math.OpenMatrix3f;
import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.utils.MatrixUtils;
import moe.plushie.armourers_workshop.init.ModLog;
import moe.plushie.armourers_workshop.utils.RenderSystem;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Opt-in render pipeline diagnostics. Enable with {@code -Daw.renderTrace=true}.
 * The trace is deliberately bounded because it is intended for client repros,
 * not as a permanent render logger.
 */
public final class RenderTrace {

    private static final boolean ENABLED = Boolean.getBoolean("aw.renderTrace");
    private static final int MAX_RECORDS = 200;
    private static final AtomicInteger RECORDS = new AtomicInteger();
    private static float lastTx = Float.NaN;
    private static float lastTy = Float.NaN;
    private static float lastTz = Float.NaN;
    private static float mvTx = Float.NaN;
    private static float mvTy = Float.NaN;
    private static float mvTz = Float.NaN;
    private static final FloatBuffer SHADER_MV = MatrixUtils.createFloatBuffer(16);
    private static long lastLogNs;

    private RenderTrace() {
    }

    public static boolean enabled() {
        return ENABLED && RECORDS.get() < MAX_RECORDS;
    }

    public static void submit(Object pass, Object renderType, OpenPoseStack.Pose sourcePose,
                              String submitPoseState, OpenPoseStack.Pose usedPose, int vertexCount) {
    }

    public static void captureModelView(float tx, float ty, float tz) {
        if (!ENABLED) {
            return;
        }
        mvTx = tx;
        mvTy = ty;
        mvTz = tz;
    }

    public static void flush(Object renderType, Object pass, OpenPoseStack.Pose sourcePose,
                             int submitPoseHash, String submitPoseState,
                             OpenPoseStack.Pose usedPose, int vertexCount) {
        if (!enabled() || usedPose == null) {
            return;
        }
        var matrix = usedPose.pose();
        if (!shouldLog(matrix.m30, matrix.m31, matrix.m32)) {
            return;
        }
        record("flush tx=" + matrix.m30 + " ty=" + matrix.m31 + " tz=" + matrix.m32
                + " sx=" + matrix.m00 + " sy=" + matrix.m11 + " sz=" + matrix.m22
                + " mvtx=" + mvTx + " mvty=" + mvTy + " mvtz=" + mvTz
                + " " + shaderModelView()
                + " usedChanged=" + !poseState(usedPose).equals(submitPoseState)
                + " vertices=" + vertexCount);
    }

    public static void channelSetup(Object renderType, Object pipeline) {
    }

    public static void channelCallback(Object renderType, Object pipeline) {
    }

    public static void channelClear(Object renderType, Object pipeline) {
    }

    private static boolean shouldLog(float tx, float ty, float tz) {
        long now = System.nanoTime();
        if (now - lastLogNs < 200_000_000L) {
            return false;
        }
        if (!Float.isNaN(lastTx)
                && Math.abs(tx - lastTx) < 0.25f
                && Math.abs(ty - lastTy) < 0.25f
                && Math.abs(tz - lastTz) < 0.25f) {
            return false;
        }
        lastTx = tx;
        lastTy = ty;
        lastTz = tz;
        lastLogNs = now;
        return true;
    }

    private static void record(String message) {
        int index = RECORDS.getAndIncrement();
        if (index < MAX_RECORDS) {
            ModLog.info("[aw.renderTrace #{} thread={}] {}", index,
                    Thread.currentThread().getName(), message);
        }
    }

    private static String identity(Object value) {
        return value == null ? "null" : Integer.toHexString(System.identityHashCode(value));
    }

    public static int poseHash(OpenPoseStack.Pose pose) {
        if (pose == null) {
            return 0;
        }
        int result = matrixHash(pose.pose());
        result = 31 * result + matrixHash(pose.normal());
        result = 31 * result + pose.properties();
        return result;
    }

    public static String poseState(OpenPoseStack.Pose pose) {
        if (pose == null) {
            return "null";
        }
        var matrix = pose.pose();
        var normal = pose.normal();
        // Matrices are serialized in column-major order, matching OpenMatrix4f.
        return "{pose=" + Arrays.toString(new float[]{
                matrix.m00, matrix.m01, matrix.m02, matrix.m03,
                matrix.m10, matrix.m11, matrix.m12, matrix.m13,
                matrix.m20, matrix.m21, matrix.m22, matrix.m23,
                matrix.m30, matrix.m31, matrix.m32, matrix.m33})
                + ",normal=" + Arrays.toString(new float[]{
                normal.m00, normal.m01, normal.m02,
                normal.m10, normal.m11, normal.m12,
                normal.m20, normal.m21, normal.m22})
                + ",properties=" + pose.properties() + "}";
    }

    private static int matrixHash(OpenMatrix4f matrix) {
        if (matrix == null) {
            return 0;
        }
        int result = 1;
        result = 31 * result + Float.floatToIntBits(matrix.m00);
        result = 31 * result + Float.floatToIntBits(matrix.m01);
        result = 31 * result + Float.floatToIntBits(matrix.m02);
        result = 31 * result + Float.floatToIntBits(matrix.m03);
        result = 31 * result + Float.floatToIntBits(matrix.m10);
        result = 31 * result + Float.floatToIntBits(matrix.m11);
        result = 31 * result + Float.floatToIntBits(matrix.m12);
        result = 31 * result + Float.floatToIntBits(matrix.m13);
        result = 31 * result + Float.floatToIntBits(matrix.m20);
        result = 31 * result + Float.floatToIntBits(matrix.m21);
        result = 31 * result + Float.floatToIntBits(matrix.m22);
        result = 31 * result + Float.floatToIntBits(matrix.m23);
        result = 31 * result + Float.floatToIntBits(matrix.m30);
        result = 31 * result + Float.floatToIntBits(matrix.m31);
        result = 31 * result + Float.floatToIntBits(matrix.m32);
        result = 31 * result + Float.floatToIntBits(matrix.m33);
        return result;
    }

    private static int matrixHash(OpenMatrix3f matrix) {
        if (matrix == null) {
            return 0;
        }
        int result = 1;
        result = 31 * result + Float.floatToIntBits(matrix.m00);
        result = 31 * result + Float.floatToIntBits(matrix.m01);
        result = 31 * result + Float.floatToIntBits(matrix.m02);
        result = 31 * result + Float.floatToIntBits(matrix.m10);
        result = 31 * result + Float.floatToIntBits(matrix.m11);
        result = 31 * result + Float.floatToIntBits(matrix.m12);
        result = 31 * result + Float.floatToIntBits(matrix.m20);
        result = 31 * result + Float.floatToIntBits(matrix.m21);
        result = 31 * result + Float.floatToIntBits(matrix.m22);
        return result;
    }

    private static String shaderModelView() {
        if (!RenderSystem.isOnRenderThread()) {
            return "shadermv=off-thread";
        }
        try {
            int program = GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            int location = GL20.glGetUniformLocation(program, "ModelViewMat");
            if (location < 0) {
                location = GL20.glGetUniformLocation(program, "iris_ModelViewMat");
            }
            if (location < 0) {
                return "shadermv=missing";
            }
            SHADER_MV.clear();
            GL20.glGetUniformfv(program, location, SHADER_MV);
            return "shadermv=" + SHADER_MV.get(12) + "," + SHADER_MV.get(13) + "," + SHADER_MV.get(14);
        } catch (Throwable exception) {
            return "shadermv=" + exception.getClass().getSimpleName();
        }
    }

    private static String glState() {
        if (!RenderSystem.isOnRenderThread()) {
            return "gl(unavailable:off-render-thread)";
        }
        try {
            var capabilities = GL.getCapabilities();
            var vao = capabilities.OpenGL30 || capabilities.GL_ARB_vertex_array_object
                    ? Integer.toString(GL30.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)) : "unsupported";
            return "gl(program=" + GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM)
                    + ",vao=" + vao
                    + ",vbo=" + GL20.glGetInteger(GL20.GL_ARRAY_BUFFER_BINDING)
                    + ",ebo=" + GL20.glGetInteger(GL20.GL_ELEMENT_ARRAY_BUFFER_BINDING) + ")";
        } catch (Throwable exception) {
            return "gl(unavailable:" + exception.getClass().getSimpleName() + ")";
        }
    }
}
