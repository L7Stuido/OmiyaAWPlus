package moe.plushie.armourers_workshop.gametest.common;

import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.client.IVertexFormat;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentBufferCompiler;
import moe.plushie.armourers_workshop.core.client.shader.ShaderVertexObject;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

public class TestRenderingPassCase {

    @Test
    public void testPassFactorySnapshotsSubmittedPose() throws ReflectiveOperationException {
        var format = (IVertexFormat) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{IVertexFormat.class},
                (proxy, method, args) -> method.getName().equals("byteSize") ? 0 : null);
        var type = (IRenderType) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{IRenderType.class},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null);
        var group = new ConcurrentBufferCompiler.Group(null, null, 0, null);
        var compiledConstructor = ConcurrentBufferCompiler.Pass.class.getDeclaredConstructor(
                IRenderType.class, IMeshData.class, float.class, SkinPartType.class, ConcurrentBufferCompiler.Group.class);
        compiledConstructor.setAccessible(true);
        var compiled = compiledConstructor.newInstance(type, new MeshData(ByteBuffer.allocate(0), 0, format), 0f, null, group);

        var passClass = Class.forName("moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingPipeline$Pass");
        var factory = passClass.getDeclaredMethod("newInstance", ConcurrentBufferCompiler.Pass.class,
                int.class, int.class, int.class, float.class, OpenPoseStack.Pose.class);
        factory.setAccessible(true);
        var incoming = new OpenPoseStack();
        incoming.translate(2, 3, 4);
        incoming.scale(1, 2, 3);
        var expected = incoming.last().copy();
        var pass = (ShaderVertexObject) factory.invoke(null, compiled, 0, 0, 0, 0f, incoming.last());

        incoming.translate(20, 30, 40);
        incoming.scale(3, 2, 1);
        incoming.last().setProperties(0);

        assertNotSame(incoming.last(), pass.pose());
        assertEquals(expected.pose(), pass.pose().pose());
        assertEquals(expected.normal(), pass.pose().normal());
        assertEquals(expected.properties(), pass.pose().properties());
    }
}
