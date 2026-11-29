package tr.curu.peaqpattern;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/** Original deterministic pixels only. No permissions, storage, network or USB I/O. */
public final class PatternActivity extends Activity {
    private PatternView pattern;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        pattern = new PatternView();
        setContentView(pattern);
        setPattern(getIntent());
        hideBars();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        setPattern(intent);
        hideBars();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) hideBars();
    }

    private void hideBars() {
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.systemBars());
        }
    }

    private void setPattern(Intent intent) {
        String requested = intent.getStringExtra("pattern");
        pattern.mode = "checker".equals(requested) ? "checker"
            : "region".equals(requested) ? "region"
            : "colors".equals(requested) ? "colors" : "solid";
        pattern.invalidate();
    }

    private final class PatternView extends View {
        private final Paint paint = new Paint();
        private String mode = "solid";

        PatternView() { super(PatternActivity.this); paint.setAntiAlias(false); }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.BLACK);
            canvas.save();
            canvas.scale(getWidth() / 1920f, getHeight() / 1080f);
            if ("checker".equals(mode)) {
                paint.setColor(Color.WHITE);
                for (int y = 0; y < 1080; y += 64) {
                    for (int x = 0; x < 1920; x += 64) {
                        if (((x / 64 + y / 64) & 1) == 0)
                            canvas.drawRect(x, y, Math.min(x + 64, 1920), Math.min(y + 64, 1080), paint);
                    }
                }
            } else if ("region".equals(mode)) {
                paint.setColor(Color.WHITE);
                canvas.drawRect(0, 0, 256, 256, paint);
            } else if ("colors".equals(mode)) {
                paint.setColor(Color.RED);
                canvas.drawRect(0, 0, 640, 1080, paint);
                paint.setColor(Color.GREEN);
                canvas.drawRect(640, 0, 1280, 1080, paint);
                paint.setColor(Color.BLUE);
                canvas.drawRect(1280, 0, 1920, 1080, paint);
            }
            canvas.restore();
        }
    }
}
