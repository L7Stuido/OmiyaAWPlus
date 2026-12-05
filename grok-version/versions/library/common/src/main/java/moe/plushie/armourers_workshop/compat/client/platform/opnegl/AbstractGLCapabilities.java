package moe.plushie.armourers_workshop.compat.client.platform.opnegl;

import org.lwjgl.opengl.GL;

public class AbstractGLCapabilities {

    public static boolean GL_ARB_vertex_array_object;
    public static boolean GL_COMPUTE_SHADER;

    static {
        var caps = GL.createCapabilities();
        GL_ARB_vertex_array_object = caps.OpenGL30 || caps.GL_ARB_vertex_array_object;
        GL_COMPUTE_SHADER = caps.OpenGL43 || caps.GL_ARB_compute_shader;
    }
}
