package moe.plushie.armourers_workshop.compat.client.platform.opnegl;

import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.compat.client.math.AbstractModelViewStack;
import moe.plushie.armourers_workshop.compat.client.platform.AbstractRenderDevice;
import moe.plushie.armourers_workshop.core.math.OpenMatrix3f;
import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenVector2f;
import moe.plushie.armourers_workshop.core.math.OpenVector4f;
import moe.plushie.armourers_workshop.init.ModDebugger;
import moe.plushie.armourers_workshop.init.event.client.ClientShaderEvent;
import moe.plushie.armourers_workshop.init.platform.EventManager;
import moe.plushie.armourers_workshop.core.utils.MatrixUtils;
import moe.plushie.armourers_workshop.utils.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

@OnlyIn(Dist.CLIENT)
public class AbstractGLDevice implements AbstractRenderDevice {

    protected final OpenVector2f polygonOffset = new OpenVector2f(0.0f, 0.0f);
    protected final AbstractModelViewStack modelViewStack = AbstractModelViewStack.getInstance();
    protected final OpenMatrix4f savedModelView = new OpenMatrix4f();
    protected final OpenMatrix4f restoredModelView = new OpenMatrix4f();
    protected final OpenMatrix4f identityMatrix = OpenMatrix4f.createScaleMatrix(1, 1, 1);
    protected final FloatBuffer modelViewBuffer = MatrixUtils.createFloatBuffer(16);
    protected OpenMatrix4f modelViewOverride;

    protected final AbstractGLObjectState objects = new AbstractGLObjectState();
    protected final AbstractGLUniformState uniforms = new AbstractGLUniformState();

    private final java.util.Map<Integer, Integer> glazingOutputs = new java.util.HashMap<>();

    public AbstractGLDevice() {
        EventManager.listen(ClientShaderEvent.Reloading.class, event -> {
            uniforms.invalidateVariables();
            glazingOutputs.clear();
        });
    }

    @Override
    public void beginTransaction() {
        beginTransaction(true);
    }

    @Override
    public void beginTransaction(boolean identityModelView) {
        uniforms.pushMatrices();
        savedModelView.set(modelViewStack.last());
        setTintColor(1.0f, 1.0f, 1.0f, 1.0f);
        setMatrixFlags(0x01);
        if (ModDebugger.wireframeRender) {
            setPolygonMode(1);
        }
    }

    @Override
    public void beginGroup() {
        objects.push();
        uniforms.pushVariables(objects.programId);
        downloadModelView(restoredModelView);
    }

    @Override
    public void draw(IMeshData meshData) {
        draw(meshData, null);
    }

    @Override
    public void draw(IMeshData meshData, OpenPoseStack.Pose pose) {
        if (pose != null && AbstractGLComputeTransform.isAvailable() && meshData.gpuBufferId() > 0) {
            uniforms.objectViewMatrix.set(OpenMatrix4f.identity());
            uniforms.objectNormalMatrix.set(OpenMatrix3f.identity());
            uniforms.matrixFlags.set(0x01);
            uniforms.applyVariables(objects.programId);
            if (modelViewOverride != null) {
                uploadModelView(modelViewOverride);
            }
            if (AbstractGLComputeTransform.draw(meshData, pose)) {
                return;
            }
            uniforms.objectViewMatrix.set(pose.pose());
            uniforms.objectNormalMatrix.set(pose.normal());
            uniforms.matrixFlags.set(pose.properties() | 0x01);
        }
        uniforms.applyVariables(objects.programId);
        if (modelViewOverride != null) {
            uploadModelView(modelViewOverride);
        }
        if (meshData instanceof Runnable handler) {
            int output = -1;
            if ((uniforms.matrixFlags.get() & moe.plushie.armourers_workshop.core.client.shader.ShaderPreprocessor.GLAZING) != 0
                    && objects.programId > 0) {
                output = glazingOutputs.computeIfAbsent(objects.programId,
                        id -> org.lwjgl.opengl.GL30.glGetFragDataLocation(id, "awWindowLayer"));
            }
            if (output > 0) drawGlazing(handler, output);
            else handler.run();
        }
    }

    // Glass owns a separate attachment. Preserve the material, normal and light of the cabin behind it.
    private void drawGlazing(Runnable draw, int output) {
        try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            var masks = stack.malloc(4 * output);
            for (int i = 0; i < output; ++i) {
                masks.position(4 * i);
                org.lwjgl.opengl.GL30.glGetBooleani_v(GL11.GL_COLOR_WRITEMASK, i, masks);
                org.lwjgl.opengl.GL30.glColorMaski(i, false, false, false, false);
            }
            try {
                draw.run();
            } finally {
                for (int i = 0; i < output; ++i) {
                    int k = 4 * i;
                    org.lwjgl.opengl.GL30.glColorMaski(i, masks.get(k) != 0, masks.get(k + 1) != 0,
                            masks.get(k + 2) != 0, masks.get(k + 3) != 0);
                }
            }
        }
    }

    @Override
    public void endGroup() {
        uploadModelView(restoredModelView);
        uniforms.popVariables(objects.programId);
        objects.pop();
    }

    @Override
    public void endTransaction() {
        if (ModDebugger.wireframeRender) {
            setPolygonMode(0);
        }

        setMatrixFlags(0x00);
        modelViewOverride = null;
        uniforms.popMatrices();
    }

    public OpenMatrix4f savedModelView() {
        return savedModelView;
    }

    @Override
    public OpenMatrix4f cameraModelView() {
        return restoredModelView;
    }

    @Override
    public void setModelViewOverride(OpenMatrix4f matrix) {
        modelViewOverride = matrix;
    }

    private void uploadModelView(OpenMatrix4f matrix) {
        int program = objects.programId;
        if (program <= 0) {
            return;
        }
        matrix.store(modelViewBuffer);
        uploadModelView(program, "ModelViewMat");
        uploadModelView(program, "iris_ModelViewMat");
    }

    private void uploadModelView(int program, String name) {
        int location = GL20.glGetUniformLocation(program, name);
        if (location != -1) {
            GL20.glUniformMatrix4fv(location, false, modelViewBuffer);
        }
    }

    private void downloadModelView(OpenMatrix4f dest) {
        int program = objects.programId;
        if (program <= 0) {
            dest.set(savedModelView);
            return;
        }
        int location = GL20.glGetUniformLocation(program, "ModelViewMat");
        if (location == -1) {
            location = GL20.glGetUniformLocation(program, "iris_ModelViewMat");
        }
        if (location == -1) {
            dest.set(savedModelView);
            return;
        }
        GL20.glGetUniformfv(program, location, modelViewBuffer);
        dest.load(modelViewBuffer);
    }

    @Override
    public void setTextureMatrix(OpenMatrix4f matrix) {
        uniforms.textureMatrix.set(matrix);
    }

    @Override
    public void setModelViewMatrix(OpenMatrix4f matrix) {
        var stored = new OpenMatrix4f();
        stored.set(matrix);
        uniforms.modelViewMatrix.set(stored);

        // submit to context
        modelViewStack.last().set(matrix);
        modelViewStack.apply();
    }

    @Override
    public void setOverlayTextureMatrix(OpenMatrix4f matrix) {
        uniforms.overlayTextureMatrix.set(matrix);
    }

    @Override
    public void setLightmapTextureMatrix(OpenMatrix4f matrix) {
        uniforms.lightmapTextureMatrix.set(matrix);
    }

    @Override
    public void setObjectViewMatrix(OpenMatrix4f matrix) {
        uniforms.objectViewMatrix.set(matrix);
    }

    @Override
    public void setObjectNormalMatrix(OpenMatrix3f matrix) {
        uniforms.objectNormalMatrix.set(matrix);
    }

    @Override
    public void setMatrixFlags(int flags) {
        uniforms.matrixFlags.set(flags);
    }

    @Override
    public void setTintColor(float r, float g, float b, float a) {
        RenderSystem.setShaderColor(r, g, b, a);
    }

    @Override
    public void setColorModulator(OpenVector4f value) {
        uniforms.colorModulator.set(value);
    }

    @Override
    public void setPolygonMode(int mode) {
        switch (mode) {
            case 1: { // line
                GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
                break;
            }
            case 0: { // fill
                GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
                break;
            }
        }
    }

    @Override
    public void setPolygonOffset(float factor, float units) {
        var newValue = new OpenVector2f(factor, units);
        if (newValue.equals(OpenVector2f.ZERO)) {
            if (!polygonOffset.equals(OpenVector2f.ZERO)) {
                RenderSystem.disablePolygonOffset();
            }
        } else {
            if (polygonOffset.equals(OpenVector2f.ZERO)) {
                RenderSystem.enablePolygonOffset();
            }
            RenderSystem.polygonOffset(factor, units);
        }
        polygonOffset.set(factor, units);
    }


    @Override
    public AbstractGLVertexBuffer createVertexBuffer(ByteBuffer bytes) {
        return new AbstractGLVertexBuffer(bytes);
    }
}
