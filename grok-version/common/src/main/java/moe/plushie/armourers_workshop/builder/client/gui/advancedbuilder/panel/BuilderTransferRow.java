package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import com.apple.library.coregraphics.CGGraphicsContext;
import com.apple.library.coregraphics.CGPoint;
import com.apple.library.coregraphics.CGRect;
import com.apple.library.foundation.NSString;
import com.apple.library.uikit.UIControl;
import com.apple.library.uikit.UIEvent;
import moe.plushie.armourers_workshop.omiya.transfer.ModelTransferClient;

/** Native side-panel rows. The toolbar's layout reserves exactly these rows while transfers are active. */
public final class BuilderTransferRow extends UIControl {
    private final Runnable requestLayout;

    public BuilderTransferRow(Runnable requestLayout) {
        super(CGRect.ZERO);
        this.requestLayout = requestLayout;
        setClipBounds(true);
    }

    @Override public void didMoveToWindow() {
        super.didMoveToWindow();
        if (window() != null) ModelTransferClient.attachSidebar(requestLayout);
        else ModelTransferClient.detachSidebar(requestLayout);
    }
    public float preferredHeight() {
        return ModelTransferClient.rowHeight();
    }
    @Override public void render(CGPoint point, CGGraphicsContext context) {
        float width = bounds().width();
        int y = 0;
        for (var row : ModelTransferClient.rows()) {
            context.drawText(new NSString(row.caption() + " " + row.percent() + "%"), 4, y + 2, 0xffeeeeee);
            context.drawText(new NSString("取消"), width - 27, y + 2, 0xffffd167);
            context.fillRect(4, y + 15, width - 4, y + 19, 0xff505050);
            context.fillRect(4, y + 15, 4 + (width - 8) * row.percent() / 100f, y + 19, 0xff67c48a);
            y += 22;
        }
        String message = ModelTransferClient.statusMessage();
        if (!message.isEmpty()) context.drawText(new NSString(message), 4, y + 2, 0xffeeeeee);
    }
    @Override public void mouseDown(UIEvent event) {
        super.mouseDown(event);
        if (event.type() != UIEvent.Type.MOUSE_LEFT_DOWN) return;
        var point = event.locationInView(this);
        int index = (int) (point.y / 22);
        var rows = ModelTransferClient.rows();
        if (point.x >= bounds().width() - 30 && point.y >= 0 && index < rows.size()) {
            ModelTransferClient.cancel(rows.get(index).id());
        }
    }
}
