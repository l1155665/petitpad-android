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
        private String guide = "";

        CursorView(AccessibilityService service) { super(service); }

        void setCursor(float x, float y, boolean selected, String guide) {
            this.x = x;
            this.y = y;
            this.selected = selected;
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
