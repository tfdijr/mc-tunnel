package io.udp2tcp.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

final class ModeSwitchView extends View {
    interface Listener {
        void onModeChanged(int index);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final String[] labels = {"服务端", "客户端"};
    private int selected;
    private Listener listener;
    private boolean hovered;

    ModeSwitchView(Context context) {
        super(context);
        setFocusable(true);
        setClickable(true);
        setContentDescription("运行模式");
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    int selected() {
        return selected;
    }

    void select(int index, boolean notify) {
        int next = index == 0 ? 0 : 1;
        if (next == selected) {
            return;
        }
        selected = next;
        invalidate();
        if (notify && listener != null) {
            listener.onModeChanged(selected);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = dp(48);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float radius = dp(14);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.parseColor("#0B1424"));
        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(Color.parseColor("#263550"));
        canvas.drawRoundRect(rect, radius, radius, paint);

        float half = w / 2f;
        float left = selected == 0 ? dp(4) : half + dp(1);
        float pillWidth = half - dp(5);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(left, dp(4), left + pillWidth, h - dp(4),
                Color.parseColor("#4D89FF"), Color.parseColor("#2D5CD2"), Shader.TileMode.CLAMP));
        rect.set(left, dp(4), left + pillWidth, h - dp(5));
        canvas.drawRoundRect(rect, dp(10), dp(10), paint);
        paint.setShader(null);

        paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        paint.setTextSize(sp(13));
        paint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = (h - metrics.bottom - metrics.top) / 2f;
        for (int i = 0; i < 2; i++) {
            if (i == selected) {
                paint.setColor(Color.WHITE);
            } else if (!isEnabled()) {
                paint.setColor(Color.parseColor("#5D6D88"));
            } else {
                paint.setColor(Color.parseColor(hovered ? "#E8EFFA" : "#8B9DBA"));
            }
            canvas.drawText(labels[i], i * half + half / 2f, baseline, paint);
        }
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(Color.parseColor("#7CA9FF"));
            rect.set(dp(1), dp(1), w - dp(1), h - dp(1));
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            hovered = true;
            invalidate();
            return true;
        }
        if (event.getAction() == MotionEvent.ACTION_UP) {
            hovered = false;
            select(event.getX() < getWidth() / 2f ? 0 : 1, true);
            performClick();
            invalidate();
            return true;
        }
        if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            hovered = false;
            invalidate();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.55f);
        invalidate();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }
}

final class LogoView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    LogoView(Context context) {
        super(context);
        setContentDescription("MC 隧道");
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int size = dp(46);
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float inset = size * 0.04f;
        float radius = size * 0.24f;
        rect.set(inset, inset, size - inset, size - inset);
        paint.setShader(new LinearGradient(0, 0, size, size,
                Color.parseColor("#4D89FF"), Color.parseColor("#1AC2A0"), Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.075f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(Color.WHITE);
        float left = size * 0.24f;
        float right = size * 0.76f;
        float top = size * 0.39f;
        float bottom = size * 0.61f;
        path.reset();
        path.moveTo(left, top);
        path.lineTo(right, top);
        path.moveTo(right - size * 0.10f, top - size * 0.10f);
        path.lineTo(right, top);
        path.lineTo(right - size * 0.10f, top + size * 0.10f);
        path.moveTo(right, bottom);
        path.lineTo(left, bottom);
        path.moveTo(left + size * 0.10f, bottom - size * 0.10f);
        path.lineTo(left, bottom);
        path.lineTo(left + size * 0.10f, bottom + size * 0.10f);
        canvas.drawPath(path, paint);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

final class DotView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color;
    private final int size;

    DotView(Context context, int sizeDp, int color) {
        super(context);
        this.size = sizeDp;
        this.color = color;
        setContentDescription("状态指示");
    }

    void setColor(int color) {
        this.color = color;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int sizePx = dp(size);
        setMeasuredDimension(resolveSize(sizePx, widthMeasureSpec), resolveSize(sizePx, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(getWidth(), getHeight()) * 0.30f;
        paint.setColor((color & 0x00FFFFFF) | 0x33000000);
        canvas.drawCircle(cx, cy, radius * 1.8f, paint);
        paint.setColor(color);
        canvas.drawCircle(cx, cy, radius, paint);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
