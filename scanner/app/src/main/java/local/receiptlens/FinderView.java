package local.receiptlens;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Visual aid only. The detector can read codes outside this guide. */
public class FinderView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public FinderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float half = Math.min(Math.min(getWidth(), getHeight()) * .34f, 138*d);
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        path.reset();
        path.moveTo(-half, -half + half * .26f);
        path.lineTo(-half, -half + 12*d);
        path.quadTo(-half, -half, -half + 12*d, -half);
        path.lineTo(-half + half * .26f, -half);
        for (int i = 0; i < 4; ++i) {
            paint.setColor(0x6600121a);
            paint.setStrokeWidth(6*d);
            canvas.drawPath(path, paint);
            paint.setColor(0xff77f4d3);
            paint.setStrokeWidth(3*d);
            canvas.drawPath(path, paint);
            canvas.rotate(90);
        }
    }
}
