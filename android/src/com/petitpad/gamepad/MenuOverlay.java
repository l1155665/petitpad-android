package com.petitpad.gamepad;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** A non-touchable accessibility overlay. All taps are explicit controller actions. */
final class MenuOverlay {
    private final AccessibilityService service;
    private CursorView view;

    MenuOverlay(AccessibilityService service) { this.service = service; }

    boolean pointer(Rect bounds, int x, int y, boolean ready) {
        if (!show(bounds)) return false;
        view.setCursor(x - bounds.left, y - bounds.top, false,
                ready ? "左杆移动 · A点选 · 右杆滑动 · B / R3退出" : "松开手柄按键并回中，开始菜单操作");
        return true;
    }

    boolean tools(Rect bounds, int x, int y, boolean selected) {
        if (!show(bounds)) return false;
        view.setCursor(x - bounds.left, y - bounds.top, selected,
                "LT保持 · 左杆上下选格 · A确认 · B关闭 · LB空手");
        return true;
    }

    /**
     * Selection marker on the current dialogue choice row: an outline around
     * the whole row plus a left arrow, so the option text inside stays readable
     * (the old centred circle covered the middle characters).
     */
    boolean dialog(Rect bounds, int left, int top, int right, int bottom) {
        if (!show(bounds)) return false;
        view.setDialog(left - bounds.left, top - bounds.top, right - bounds.left, bottom - bounds.top,
                "左杆/十字键 上下选择 · A确认 · B返回");
        return true;
    }

    private boolean show(Rect bounds) {
        if (view != null) return true;
        CursorView next = new CursorView(service);
        next.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(bounds.width(), bounds.height(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = bounds.left;
        params.y = bounds.top;
        params.setTitle("PetitPad menu navigation");
        try {
            service.getSystemService(WindowManager.class).addView(next, params);
            view = next;
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    void hide() {
        if (view == null) return;
        CursorView old = view;
        view = null;
        try { service.getSystemService(WindowManager.class).removeViewImmediate(old); }
        catch (IllegalArgumentException ignored) { }
    }

    private static final class CursorView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float x, y;
        private boolean selected;
        private boolean dialogMode;
        private float dl, dt, dr, db;
        private String guide = "";

        CursorView(AccessibilityService service) { super(service); }

        void setCursor(float x, float y, boolean selected, String guide) {
            this.x = x;
            this.y = y;
            this.selected = selected;
            this.dialogMode = false;
            this.guide = guide;
            invalidate();
        }

        void setDialog(float l, float t, float r, float b, String guide) {
            this.x = (l + r) / 2f;
            this.y = (t + b) / 2f;
            this.dl = l; this.dt = t; this.dr = r; this.db = b;
            this.dialogMode = true;
            this.guide = guide;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = Math.max(1f, getHeight() / 800f);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(17 * scale);
            float width = paint.measureText(guide) + 24 * scale;
            float center = getWidth() / 2f;
            paint.setColor(0xc8222632);
            canvas.drawRoundRect(center - width / 2, 12 * scale, center + width / 2, 42 * scale,
                    8 * scale, 8 * scale, paint);
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(guide, center, 33 * scale, paint);
            if (dialogMode) {
                // Row outline + left arrow only: nothing is drawn over the text.
                float pad = 8 * scale;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(6 * scale);
                paint.setColor(0xdd222632);
                canvas.drawRoundRect(dl - pad, dt - pad, dr + pad, db + pad, 18 * scale, 18 * scale, paint);
                paint.setStrokeWidth(3 * scale);
                paint.setColor(0xfffce96e);
                canvas.drawRoundRect(dl - pad, dt - pad, dr + pad, db + pad, 18 * scale, 18 * scale, paint);
                float ax = dl - 26 * scale;
                float ay = (dt + db) / 2f;
                android.graphics.Path arrow = new android.graphics.Path();
                arrow.moveTo(ax - 14 * scale, ay);
                arrow.lineTo(ax + 10 * scale, ay - 15 * scale);
                arrow.lineTo(ax + 10 * scale, ay + 15 * scale);
                arrow.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xdd222632);
                canvas.drawPath(arrow, paint);
                paint.setColor(0xfffce96e);
                arrow.reset();
                arrow.moveTo(ax - 8 * scale, ay);
                arrow.lineTo(ax + 6 * scale, ay - 10 * scale);
                arrow.lineTo(ax + 6 * scale, ay + 10 * scale);
                arrow.close();
                canvas.drawPath(arrow, paint);
                paint.setStyle(Paint.Style.FILL);
                return;
            }
            if (x < 0 || y < 0) return;
            float radius = (selected ? 27 : 13) * scale;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5 * scale);
            paint.setColor(0xff222632);
            canvas.drawCircle(x, y, radius, paint);
            paint.setStrokeWidth(2.5f * scale);
            paint.setColor(0xfffce96e);
            canvas.drawCircle(x, y, radius, paint);
            canvas.drawLine(x - radius - 4 * scale, y, x - radius / 2, y, paint);
            canvas.drawLine(x + radius / 2, y, x + radius + 4 * scale, y, paint);
            canvas.drawLine(x, y - radius - 4 * scale, x, y - radius / 2, paint);
            canvas.drawLine(x, y + radius / 2, x, y + radius + 4 * scale, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
