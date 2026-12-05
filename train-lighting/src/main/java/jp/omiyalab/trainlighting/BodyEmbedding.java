package jp.omiyalab.trainlighting;

import java.util.UUID;

/** A physical Flywheel visualization root and its children share the same source UUID. */
public interface BodyEmbedding {
    void omiya$markBody(UUID owner);
}
