package com.edward.stickermaker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** The big square preview in the editor. Shows the picture and handles crop dragging, taps, brushing and moving the caption. */
public class EditView extends View {
    public static final int OUTPUT = 0, CROP = 1, TAP = 2, BRUSH = 3, TEXT = 4;

    public interface Listener {
        /** The finger just went down: a crop drag, brush stroke or caption move is starting. */
        void dragStarted();
        void tapped(float nx, float ny);
        void brush(float nx, float ny, float radiusPx, int action);
        void textMoved(float nx, float ny);
    }

    private Bitmap shown;
    private String message = "";
    private int mode = OUTPUT;
    private EditSpec spec;
    private Listener listener;
    private boolean squareCrop;
    public float brushDp = 22;

    private final RectF img = new RectF();
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint checker = new Paint();
    private final Paint dim = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG), handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), msg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float brushX = -1, brushY = -1;

    public EditView(Context c) {
        super(c);
        int s = Ui.dp(c, 8);
        Bitmap cb = Bitmap.createBitmap(s * 2, s * 2, Bitmap.Config.ARGB_8888);
        Canvas cc = new Canvas(cb);
        int a = Ui.dark ? 0xFF2A3348 : 0xFFE6E9EF, b = Ui.dark ? 0xFF1E2638 : 0xFFFFFFFF;
        cc.drawColor(b);
        Paint p = new Paint();
        p.setColor(a);
        cc.drawRect(0, 0, s, s, p);
        cc.drawRect(s, s, 2 * s, 2 * s, p);
        checker.setShader(new BitmapShader(cb, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        dim.setColor(0x99000000);
        line.setColor(0xFFFFFFFF);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 2));
        handle.setColor(Ui.ACCENT);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Ui.dp(c, 2));
        ring.setColor(0xFFFFFFFF);
        ring.setShadowLayer(3, 0, 0, 0xFF000000);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        msg.setColor(Ui.MUTED);
        msg.setTextAlign(Paint.Align.CENTER);
        msg.setTextSize(Ui.dp(c, 15));
    }

    public void setListener(Listener l) { listener = l; }
    public void setSpec(EditSpec s) { spec = s; invalidate(); }
    public void setMode(int m) { mode = m; brushX = -1; invalidate(); }
    public int mode() { return mode; }
    public void setSquare(boolean sq) { squareCrop = sq; }
    public void setMessage(String m) { message = m; shown = null; invalidate(); }

    public void show(Bitmap b) {
        shown = b;
        message = "";
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int size = MeasureSpec.getSize(w);
        int hs = MeasureSpec.getSize(h);
        // leave room for the controls underneath (and the keyboard when typing a caption)
        if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED && hs > 0) size = Math.min(size, Math.round(hs * 0.62f));
        setMeasuredDimension(MeasureSpec.getSize(w), size);
    }

    @Override protected void onDraw(Canvas c) {
        float pad = Ui.dp(getContext(), 12);
        float W = getWidth() - 2 * pad, H = getHeight() - 2 * pad;
        if (shown == null) {
            c.drawText(message, getWidth() / 2f, getHeight() / 2f, msg);
            return;
        }
        float sc = Math.min(W / shown.getWidth(), H / shown.getHeight());
        float dw = shown.getWidth() * sc, dh = shown.getHeight() * sc;
        img.set((getWidth() - dw) / 2f, (getHeight() - dh) / 2f, (getWidth() + dw) / 2f, (getHeight() + dh) / 2f);
        c.drawRect(img, checker);
        c.drawBitmap(shown, null, img, bmpPaint);

        if (mode == CROP && spec != null) {
            RectF r = cropRect();
            Path p = new Path();
            p.setFillType(Path.FillType.EVEN_ODD);
            p.addRect(img, Path.Direction.CW);
            p.addRect(r, Path.Direction.CW);
            c.drawPath(p, dim);
            c.drawRect(r, line);
            float hr = Ui.dp(getContext(), 7);
            c.drawCircle(r.left, r.top, hr, handle);
            c.drawCircle(r.right, r.top, hr, handle);
            c.drawCircle(r.left, r.bottom, hr, handle);
            c.drawCircle(r.right, r.bottom, hr, handle);
        }
        if (mode == BRUSH && brushX >= 0) c.drawCircle(brushX, brushY, Ui.dp(getContext(), brushDp), ring);
    }

    private RectF cropRect() {
        return new RectF(img.left + spec.left * img.width(), img.top + spec.top * img.height(),
                img.left + spec.right * img.width(), img.top + spec.bottom * img.height());
    }

    // ---------- touch ----------

    private int dragCorner = -1; // 0 tl, 1 tr, 2 bl, 3 br, 4 move
    private float lastX, lastY;

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (shown == null || spec == null || listener == null || img.width() <= 0) return false;
        float x = e.getX(), y = e.getY();
        float nx = clamp((x - img.left) / img.width()), ny = clamp((y - img.top) / img.height());
        switch (mode) {
            case CROP: return cropTouch(e, x, y);
            case TAP:
                if (e.getAction() == MotionEvent.ACTION_UP && img.contains(x, y)) listener.tapped(nx, ny);
                return true;
            case BRUSH: {
                int a = e.getActionMasked();
                brushX = x; brushY = y;
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) brushX = -1;
                float radiusPx = Ui.dp(getContext(), brushDp) / img.width() * shown.getWidth();
                if (a == MotionEvent.ACTION_DOWN) listener.dragStarted();
                // fast strokes arrive as several points in one event
                for (int i = 0; i < e.getHistorySize(); i++)
                    listener.brush(clamp((e.getHistoricalX(i) - img.left) / img.width()), clamp((e.getHistoricalY(i) - img.top) / img.height()), radiusPx, a);
                listener.brush(nx, ny, radiusPx, a);
                invalidate();
                getParent().requestDisallowInterceptTouchEvent(a != MotionEvent.ACTION_UP);
                return true;
            }
            case TEXT:
                getParent().requestDisallowInterceptTouchEvent(e.getActionMasked() != MotionEvent.ACTION_UP);
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) listener.dragStarted();
                listener.textMoved(nx, ny);
                return true;
        }
        return false;
    }

    private boolean cropTouch(MotionEvent e, float x, float y) {
        RectF r = cropRect();
        float grab = Ui.dp(getContext(), 30);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragCorner = -1;
                float[][] pts = {{r.left, r.top}, {r.right, r.top}, {r.left, r.bottom}, {r.right, r.bottom}};
                double best = grab;
                for (int i = 0; i < 4; i++) { // the nearest corner, not just the first one in reach
                    double dist = Math.hypot(x - pts[i][0], y - pts[i][1]);
                    if (dist < best) { best = dist; dragCorner = i; }
                }
                if (dragCorner < 0 && r.contains(x, y)) dragCorner = 4;
                lastX = x; lastY = y;
                getParent().requestDisallowInterceptTouchEvent(true);
                if (dragCorner >= 0) listener.dragStarted();
                return dragCorner >= 0;
            case MotionEvent.ACTION_MOVE: {
                if (dragCorner < 0) return false;
                float dx = (x - lastX) / img.width(), dy = (y - lastY) / img.height();
                lastX = x; lastY = y;
                float min = 0.06f;
                if (dragCorner == 4) {
                    dx = Math.max(-spec.left, Math.min(1 - spec.right, dx));
                    dy = Math.max(-spec.top, Math.min(1 - spec.bottom, dy));
                    spec.left += dx; spec.right += dx; spec.top += dy; spec.bottom += dy;
                } else {
                    if (dragCorner == 0 || dragCorner == 2) spec.left = Math.max(0, Math.min(spec.right - min, spec.left + dx));
                    else spec.right = Math.min(1, Math.max(spec.left + min, spec.right + dx));
                    if (dragCorner == 0 || dragCorner == 1) spec.top = Math.max(0, Math.min(spec.bottom - min, spec.top + dy));
                    else spec.bottom = Math.min(1, Math.max(spec.top + min, spec.bottom + dy));
                    if (squareCrop) makeSquare(dragCorner);
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragCorner = -1;
                return true;
        }
        return true;
    }

    /** Keeps the crop square in real pixels, anchored at the corner opposite the one being dragged. */
    private void makeSquare(int corner) {
        float iw = shown.getWidth(), ih = shown.getHeight();
        float side = Math.min((spec.right - spec.left) * iw, (spec.bottom - spec.top) * ih);
        float fw = side / iw, fh = side / ih;
        if (corner == 0 || corner == 2) spec.left = spec.right - fw; else spec.right = spec.left + fw;
        if (corner == 0 || corner == 1) spec.top = spec.bottom - fh; else spec.bottom = spec.top + fh;
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
