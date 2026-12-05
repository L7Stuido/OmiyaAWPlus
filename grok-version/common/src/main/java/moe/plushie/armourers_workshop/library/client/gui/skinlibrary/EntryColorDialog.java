package moe.plushie.armourers_workshop.library.client.gui.skinlibrary;

import com.apple.library.coregraphics.CGGraphicsContext;
import com.apple.library.coregraphics.CGPoint;
import com.apple.library.coregraphics.CGRect;
import com.apple.library.foundation.NSString;
import com.apple.library.uikit.UIColor;
import com.apple.library.uikit.UIControl;
import com.apple.library.uikit.UIEvent;
import com.apple.library.uikit.UIView;
import moe.plushie.armourers_workshop.core.client.gui.widget.ConfirmDialog;
import moe.plushie.armourers_workshop.core.client.gui.widget.HSBSliderBox;
import moe.plushie.armourers_workshop.core.utils.Colors;

final class EntryColorDialog extends ConfirmDialog {
    private final HSBSliderBox hue = new HSBSliderBox(HSBSliderBox.Type.HUE, new CGRect(12, 86, 142, 12));
    private final UIView preview = new UIView(new CGRect(165, 24, 62, 22));
    private final float[] hsb;
    private Integer color;

    EntryColorDialog(Integer current) {
        setFrame(new CGRect(0, 0, 240, 137));
        setTitle(new NSString("条目底色"));
        color = current;
        hsb = Colors.RGBtoHSB(current != null ? current : 0xff5555);
        hue.setValueWithComponents(hsb);
        hue.addTarget(this, UIControl.Event.VALUE_CHANGED, (dialog, sender) -> {
            hsb[0] = hue.value();
            selectColor();
        });
        addSubview(new ColorField(new CGRect(12, 23, 142, 59)));
        addSubview(hue);
        addSubview(preview);
        messageLabel.setFrame(new CGRect(165, 48, 65, 14));
        var reset = buildButton(163, 75, 66, 20, (dialog, sender) -> {
            color = null;
            refreshPreview();
        });
        reset.setTitle(new NSString("恢复默认"), UIControl.State.ALL);
        refreshPreview();
    }

    String value() {
        return color == null ? "-" : String.format("#%06X", color);
    }

    private void selectColor() {
        color = Colors.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xffffff;
        refreshPreview();
    }

    private void refreshPreview() {
        preview.setBackgroundColor(color == null ? UIColor.CLEAR : UIColor.of(0xff000000 | color));
        setMessage(new NSString(color == null ? "默认底色" : value()));
    }

    private final class ColorField extends UIControl {
        ColorField(CGRect frame) {
            super(frame);
        }

        @Override
        public void render(CGPoint point, CGGraphicsContext context) {
            super.render(point, context);
            float w = bounds().width, h = bounds().height;
            // AW's gradient runs down the Y axis. Turn the white-to-hue layer horizontally.
            context.saveGraphicsState();
            context.translateCTM(0, h, 0);
            context.rotateCTM(0, 0, -90);
            context.fillRect(0, 0, h, w, 0xffffffff, Colors.HSBtoRGB(hsb[0], 1, 1));
            context.restoreGraphicsState();
            context.fillRect(0, 0, w, h, 0x00000000, 0xff000000);
            if (color != null) {
                float x = 3 + (w - 6) * hsb[1], y = 3 + (h - 6) * (1 - hsb[2]);
                context.strokeRect(new CGRect(x - 2, y - 2, 4, 4), 1, 0xff000000);
                context.strokeRect(new CGRect(x - 1, y - 1, 2, 2), 1, 0xffffffff);
            }
        }

        @Override
        public void mouseDown(UIEvent event) {
            update(event);
            super.mouseDown(event);
        }

        @Override
        public void mouseDragged(UIEvent event) {
            update(event);
            super.mouseDragged(event);
        }

        private void update(UIEvent event) {
            var point = event.locationInView(this);
            hsb[1] = Math.clamp(point.x / (bounds().width - 1), 0f, 1f);
            hsb[2] = 1 - Math.clamp(point.y / (bounds().height - 1), 0f, 1f);
            selectColor();
        }
    }
}
