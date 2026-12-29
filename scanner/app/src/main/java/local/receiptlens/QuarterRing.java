package local.receiptlens;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Values in the accessible legend below the chart also name the colored arcs. */
final class QuarterRing extends View {
    static final int GREEN = 0xff58dbad, BLUE = 0xff83b7ff, PINK = 0xffef92be, GRAY = 0xff657982;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final double[] portions;
    private final int[] colors = {GREEN, BLUE, PINK, GRAY};

    QuarterRing(Context context, QuarterReport report) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        portions = new double[]{report.domestic, report.other, report.legacy, report.remaining()};
        double total = 0;
        for (double value : portions) total += Math.max(0, Math.round(value / 100));
        for (int i = 0; i < portions.length; i++)
            portions[i] = total > 0 ? Math.max(0, Math.round(portions[i] / 100)) / total : 0;
        paint.setStyle(Paint.Style.STROKE);
    }

    double percent(int i) { return 100 * portions[i]; }

    @Override protected void onDraw(Canvas canvas) {
        float r = Math.min(getHeight(), getWidth()) * .39f;
        float x = getWidth() / 2f, y = getHeight() / 2f;
        oval.set(x-r, y-r, x+r, y+r);
        paint.setStrokeWidth(r * .40f);
        float angle = -90;
        for (int i = 0; i < portions.length; i++) {
            float arc = (float) (360 * portions[i]);
            if (arc <= 0) continue;
            float gap = arc >= 359.99f ? 0 : Math.min(1.6f, arc * .2f);
            paint.setColor(colors[i]);
            canvas.drawArc(oval, angle + gap / 2, arc - gap, false, paint);
            angle += arc;
        }
    }
}
