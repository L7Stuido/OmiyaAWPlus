package jp.omiyalab.trainlighting;

/** Access the tile most recently sent to the block atlas, including interpolated frames. */
public interface OpticalSpriteFrame {
    int omiya$currentPixel(int x, int y);
    long omiya$uploadVersion();
}
