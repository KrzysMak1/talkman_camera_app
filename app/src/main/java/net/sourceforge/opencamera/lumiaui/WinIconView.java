// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Line icons of the Photos command bar, drawn here (no Windows artwork) on a 20 x 20 grid. */
public final class WinIconView extends View {
    public enum Icon { PICTURE, SHARE, EDIT, DELETE, MORE, SAVE, CLOSE, FRAMES, TRIM }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private final Icon icon;
    private final float size;

    /** @param size side of the icon square in pixels; it is centred in the view. */
    public WinIconView(Context context, Icon icon, float size) {
        super(context);
        this.icon = icon;
        this.size = size;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int side = (int) Math.ceil(size);
        setMeasuredDimension(resolveSize(side, widthSpec), resolveSize(side, heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        float k = size / 20f;
        canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
        canvas.scale(k, k);
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.25f);
        path.rewind();
        switch (icon) {
            case PICTURE:
                canvas.drawRect(0.5f, 0.5f, 19.5f, 19.5f, paint);
                path.moveTo(1, 16); path.lineTo(7, 5); path.lineTo(15, 19); path.lineTo(1, 19); path.close();
                path.moveTo(12, 10); path.lineTo(14, 7.5f); path.lineTo(19, 14); path.lineTo(19, 19);
                path.lineTo(17, 19); path.close();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                break;
            case SHARE:
                path.moveTo(6, 4); path.lineTo(2.5f, 4); path.lineTo(2.5f, 18); path.lineTo(16.5f, 18);
                path.lineTo(16.5f, 13.5f);
                path.moveTo(13, 1.5f); path.lineTo(19, 6.5f); path.lineTo(13, 11.5f); path.lineTo(13, 9);
                path.cubicTo(9.5f, 9, 7, 10.5f, 5.5f, 13.5f);
                path.cubicTo(5.5f, 7.5f, 8.5f, 4.5f, 13, 4.5f); path.close();
                canvas.drawPath(path, paint);
                break;
            case EDIT:
                path.moveTo(9, 17); path.lineTo(0.5f, 17); path.lineTo(0.5f, 2.5f); path.lineTo(19.5f, 2.5f);
                path.lineTo(19.5f, 10);
                path.moveTo(1, 13); path.lineTo(6, 8); path.lineTo(10.5f, 13); path.lineTo(13, 10.5f);
                path.moveTo(10, 19.5f); path.lineTo(11, 16); path.lineTo(17.5f, 9.5f); path.lineTo(20, 12);
                path.lineTo(13.5f, 18.5f); path.close();
                canvas.drawPath(path, paint);
                canvas.drawPoint(15, 6, paint);
                break;
            case DELETE:
                path.moveTo(2, 3.5f); path.lineTo(18, 3.5f);
                path.moveTo(7, 3.5f); path.lineTo(7, 0.8f); path.lineTo(13, 0.8f); path.lineTo(13, 3.5f);
                path.moveTo(3.5f, 3.5f); path.lineTo(3.5f, 17); path.quadTo(3.5f, 19.2f, 6, 19.2f);
                path.lineTo(14, 19.2f); path.quadTo(16.5f, 19.2f, 16.5f, 17); path.lineTo(16.5f, 3.5f);
                for (float x = 7; x <= 13; x += 3) { path.moveTo(x, 7); path.lineTo(x, 16); }
                canvas.drawPath(path, paint);
                break;
            case MORE:
                paint.setStyle(Paint.Style.FILL);
                for (float x = 4; x <= 16; x += 6) canvas.drawCircle(x, 10, 1.2f, paint);
                break;
            case SAVE:
                path.moveTo(1, 1); path.lineTo(14, 1); path.lineTo(14, 4);
                path.moveTo(1, 1); path.lineTo(1, 14); path.lineTo(4, 16);
                path.moveTo(4.5f, 4.5f); path.lineTo(19, 4.5f); path.lineTo(19, 19); path.lineTo(6.5f, 19);
                path.lineTo(4.5f, 17); path.close();
                path.moveTo(7.5f, 4.5f); path.lineTo(7.5f, 10); path.lineTo(16, 10); path.lineTo(16, 4.5f);
                path.moveTo(8.5f, 19); path.lineTo(8.5f, 13.5f); path.lineTo(15.5f, 13.5f); path.lineTo(15.5f, 19);
                canvas.drawPath(path, paint);
                break;
            case CLOSE:
                canvas.drawLine(3, 3, 17, 17, paint);
                canvas.drawLine(17, 3, 3, 17, paint);
                break;
            case FRAMES:
                canvas.drawRect(1, 3, 19, 17, paint);
                for (float y = 4.5f; y < 16; y += 3) {
                    canvas.drawLine(1, y, 3.5f, y, paint);
                    canvas.drawLine(16.5f, y, 19, y, paint);
                }
                path.moveTo(4, 16); path.lineTo(8, 7); path.lineTo(13, 16); path.close();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                break;
            case TRIM:
                oval.set(6, 7, 14, 13);
                canvas.drawRect(oval, paint);
                canvas.drawLine(1, 7, 1, 13, paint);
                canvas.drawLine(3.5f, 7, 3.5f, 13, paint);
                canvas.drawLine(16.5f, 7, 16.5f, 13, paint);
                canvas.drawLine(19, 7, 19, 13, paint);
                for (float x = 6; x <= 14; x += 8) {
                    canvas.drawLine(x, 1, x, 5, paint);
                    canvas.drawLine(x, 15, x, 19, paint);
                }
                break;
            default:
                break;
        }
    }
}
