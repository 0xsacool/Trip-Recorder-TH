package org.triprecorderng;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.FrameMetrics;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Runs against both source revisions in the isolated QA package. No recorder service is declared. */
public final class NavigationTest extends Instrumentation {
    private Bundle args;
    private MainActivity activity;
    private LinearLayout[] tabs;

    @Override public void onCreate(Bundle args) { super.onCreate(args); this.args = args; start(); }

    private <T> T ui(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        runOnMainSync(task);
        return task.get();
    }

    private Object field(String name) throws Exception {
        java.lang.reflect.Field f = MainActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(activity);
    }

    private void open(String theme, SharedMotionController.Mode mode) throws Exception {
        Context c = getTargetContext();
        Prefs.setDashboardTheme(c, theme);
        Prefs.setMotionMode(c, mode);
        activity = (MainActivity)startActivitySync(new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("skip_alert", true));
        waitForIdleSync();
        tabs = (LinearLayout[])field("tabViews");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private void tap(int i) {
        // Parked input exists only in the isolated test process.
        RecorderService.live.running = true;
        RecorderService.live.speed = 0;
        RecorderService.live.driveWall = System.currentTimeMillis();
        tabs[i].performClick();
    }

    private Object stripMethod(Object strip, String name) throws Exception {
        java.lang.reflect.Method method = strip.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(strip);
    }

    private void assertVisibleTab(int target) throws Exception {
        FrameLayout content = (FrameLayout)field("content");
        Object[] pages = (Object[])field("pages");
        check((int)field("tab") == target && content.getChildCount() == 1
                && content.getChildAt(0) == pages[target], "only the destination is attached");
        View page = content.getChildAt(0);
        check(page.getVisibility() == View.VISIBLE && page.getAlpha() == 1f
                && page.getTranslationX() == 0f && page.getTranslationY() == 0f,
                "destination stays still and opaque");
        check(content.getForeground() == null, "no page shade");
        check((int)stripMethod(field("navView"), "selectedIndex") == target, "artwork lands on the destination");
        for (int i = 0; i < tabs.length; i++)
            check(tabs[i].isSelected() == (i == target), "only the destination button is selected");
        boolean toggleShown = ((View)field("menuToggle")).getVisibility() == View.VISIBLE;
        check(toggleShown == (target == 0 && Prefs.dashboardMenuMode(getTargetContext()) != DashboardMenu.ALWAYS),
                "dashboard toolbar agrees with the selected tab");
    }

    private void firstFrame(int target) throws Exception {
        FutureTask<Void> frame = new FutureTask<>(() -> { assertVisibleTab(target); return null; });
        ui(() -> {
            tap(target);
            View decor = activity.getWindow().getDecorView();
            decor.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    decor.getViewTreeObserver().removeOnPreDrawListener(this);
                    frame.run();
                    return true;
                }
            });
            return true;
        });
        frame.get(4, java.util.concurrent.TimeUnit.SECONDS);
    }

    private void assertGrUnderline(int target) throws Exception {
        View strip = (View)field("navView");
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                strip.getWidth(), strip.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        try {
            strip.draw(new android.graphics.Canvas(bitmap));
            for (int i = 0; i < tabs.length; i++) {
                View button = tabs[i];
                int pixel = bitmap.getPixel((button.getLeft() + button.getRight()) / 2, button.getBottom() - 1);
                check((pixel == 0xFFF01829) == (i == target), "GR paints a red line only in the new tab");
            }
        } finally {
            bitmap.recycle();
        }
    }

    private void settled(int tab) throws Exception {
        SystemClock.sleep(280);
        ui(() -> {
            FrameLayout content = (FrameLayout)field("content");
            check((int)field("tab") == tab && content.getChildCount() == 1, "selected tab " + tab);
            View page = content.getChildAt(0);
            check(page.getAlpha() == 1f && page.getTranslationX() == 0 && page.getTranslationY() == 0,
                    "resting transform " + tab);
            check(field("navigationAnimator") == null, "clock retained at rest");
            return true;
        });
    }

    private void close() throws Exception {
        ui(() -> { activity.finish(); return true; });
        waitForIdleSync();
    }

    private void exercise() throws Exception {
        Context c = getTargetContext();
        Prefs.setDashboardMenuMode(c, DashboardMenu.TAP);
        for (String theme : Prefs.dashboardThemes()) {
            open(theme, SharedMotionController.Mode.FULL);
                        ui(() -> {
                tap(1);
                assertVisibleTab(1);
                android.animation.ValueAnimator clock = (android.animation.ValueAnimator)field("navigationAnimator");
                check(clock != null, "adjacent parked FULL clock");
                clock.setCurrentPlayTime(30);
                Object strip = field("navView");
                float progress = (float)stripMethod(strip, "selectionProgress");
                check(progress > 0f && progress < 1f, "selection is still expanding");
                assertVisibleTab(1);
                if (Prefs.THEME_GR.equals(theme)) assertGrUnderline(1);
                tap(0);
                assertVisibleTab(0);
                check(Math.abs((float)stripMethod(strip, "selectionProgress") - progress) < .01f,
                        "reversal starts from the current progress");
                tap(5);
                assertVisibleTab(5);
                check(field("navigationAnimator") == null, "jump across tabs is instant");
                return true;
            });
            firstFrame(0);
            for (SharedMotionController.Mode mode : SharedMotionController.Mode.values()) {
                Prefs.setMotionMode(c, mode);
                for (int i = 1; i <= 6; i++) {
                    final int target = i % 6;
                    firstFrame(target);
                }
                ui(() -> {
                    tap(1);
                    assertVisibleTab(1);
                    if (mode != SharedMotionController.Mode.FULL)
                        check(field("navigationAnimator") == null, "REDUCED and OFF are instant");
                    tap(4);
                    assertVisibleTab(4);
                    tap(3);
                    assertVisibleTab(3);
                    tap(4);
                    assertVisibleTab(4);
                    return true;
                });
                settled(4);
                ui(() -> { tap(1); ((View)field("settingButton")).performClick(); activity.onBackPressed(); return true; });
                settled(1);
                firstFrame(0);
            }
            ui(() -> {
                RecorderService.live.speed = 18;
                tabs[1].performClick();
                assertVisibleTab(1);
                check(field("navigationAnimator") == null, "moving vehicle selection is instant");
                RecorderService.live.speed = 0;
                RecorderService.live.driveWall = 0;
                tabs[2].performClick();
                check(field("navigationAnimator") == null, "unknown vehicle state selection is instant");
                tap(3);
                callActivityOnPause(activity);
                check(field("navigationAnimator") == null, "pause");
                callActivityOnResume(activity);
                return true;
            });
            settled(3);
            ui(() -> { tap(2); activity.onBackPressed(); return true; });
            waitForIdleSync();
            check(activity.isFinishing() || activity.isDestroyed(), "Back during transition");
android.util.Log.i("TripNavigationQA", "PASS " + theme);
        }
        open(Prefs.THEME_CLASSIC, SharedMotionController.Mode.FULL);
        for (String theme : Prefs.dashboardThemes()) {
            ui(() -> {
                ((View)field("settingButton")).performClick();
                Prefs.setDashboardTheme(c, theme);
                activity.onBackPressed();
                check(((boolean) field("bottomNav")) != Prefs.THEME_CLASSIC.equals(theme), "navigation axis");
                return true;
            });
            settled(0);
        }
        close();
        Prefs.setDashboardMenuMode(c, DashboardMenu.AUTO);
        open(Prefs.THEME_CLASSIC, SharedMotionController.Mode.FULL);
        SystemClock.sleep(DashboardMenu.AUTO_HIDE_MS + 650);
        ui(() -> {
            check(!((View)field("navView")).isShown(), "idle navigation hide");
            ((View)field("menuToggle")).performClick();
            check(((View)field("navView")).isShown(), "restore navigation");
            tap(1);
            return true;
        });
        settled(1);
        android.widget.ListView list = (android.widget.ListView)field("tripsList");
        check(list != null && list.getCount() >= 4, "populated My Trips");
        ui(() -> { list.setSelectionFromTop(2, -8); return true; });
        waitForIdleSync();
        int first = ui(() -> list.getFirstVisiblePosition());
        int top = ui(() -> list.getChildAt(0).getTop());
        ui(() -> { tap(4); return true; });
        settled(4);
        ui(() -> {
            activity.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW);
            Object[] pages = (Object[])field("pages");
            for (int i = 0; i < pages.length; i++) if (i != 4) check(pages[i] == null, "release hidden tab");
            tap(1);
            return true;
        });
        settled(1);
        ui(() -> {
            android.widget.ListView restored = (android.widget.ListView)field("tripsList");
            check(restored.getFirstVisiblePosition() == first && restored.getChildAt(0).getTop() == top,
                    "trip scroll restoration");
            return true;
        });
        close();
    }

    private String profile() throws Exception {
        open(Prefs.THEME_NISMO, SharedMotionController.Mode.FULL);
        for (int i = 0; i < 6; i++) {
            final int target = i;
            ui(() -> { tap(target); return true; });
            SystemClock.sleep(260);
        }
        HandlerThread worker = new HandlerThread("frame-metrics");
        worker.start();
        ArrayList<Long> frames = new ArrayList<>();
        int[] dropped = {0};
        Window.OnFrameMetricsAvailableListener listener = (window, frame, lost) -> {
            frames.add(frame.getMetric(FrameMetrics.TOTAL_DURATION));
            dropped[0] += lost;
        };
        Handler handler = new Handler(worker.getLooper());
        activity.getWindow().addOnFrameMetricsAvailableListener(listener, handler);
        int[] sequence = {0,1,2,3,4,5,4,3,2,1};
        ArrayList<Long> taps = new ArrayList<>();
        int animated = 0;
        for (int round = 0; round < 6; round++) {
            for (int target : sequence) {
                boolean running = ui(() -> {
                    long start = System.nanoTime();
                    tap(target);
                    taps.add(System.nanoTime() - start);
                    return field("navigationAnimator") != null;
                });
                if (running) animated++;
                SystemClock.sleep(270);
            }
        }
        activity.getWindow().removeOnFrameMetricsAvailableListener(listener);
        worker.quitSafely();
        worker.join();
        long pssKb = android.os.Debug.getPss();
        close();
        Collections.sort(frames);
        Collections.sort(taps);
        check(!frames.isEmpty(), "no frame samples");
        int slow = 0;
        for (long ns : frames) if (ns > 16666667L) slow++;
        int n = frames.size();
        return "frames=" + n + " over16ms=" + slow + " pssKiB=" + pssKb + " droppedMetrics=" + dropped[0]
                + " animatedTaps=" + animated + " tapP95ms=" + taps.get((int)Math.ceil(.95*taps.size())-1)/1e6
                + " p50ms=" + frames.get((n-1)/2)/1e6 + " p95ms=" + frames.get((int)Math.ceil(.95*n)-1)/1e6;
    }

    private void artwork() throws Exception {
        Context c = getTargetContext();
        ArrayList<String> themes = new ArrayList<>(java.util.Arrays.asList(Prefs.dashboardThemes()));
        themes.add("classic-light");
        for (String variant : themes) {
            boolean light = variant.equals("classic-light");
            String theme = light ? Prefs.THEME_CLASSIC : variant;
            Prefs.setAppearanceMode(c, light ? Appearance.LIGHT : Appearance.DARK);
            open(theme, SharedMotionController.Mode.OFF);
            ui(() -> { tap(2); return true; });
            waitForIdleSync();
            ui(() -> {
                View strip = (View)field("navView");
                android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(strip.getWidth(),
                        strip.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                strip.draw(new android.graphics.Canvas(bitmap));
                java.io.File file = new java.io.File(c.getExternalFilesDir(null), variant + ".png");
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out), "capture " + theme);
                } finally { bitmap.recycle(); }
                return true;
            });
            close();
        }
        Prefs.setAppearanceMode(c, Appearance.DARK);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context c = getTargetContext();
            check(c.getPackageName().equals("org.triprecorderng.preview"), "isolated QA package required");
            L.setSetting(c, "en");
            Prefs.setDashboardMenuMode(c, DashboardMenu.ALWAYS);
            Prefs.setDashboardHeaderMode(c, DashboardMenu.ALWAYS);
            DemoData.insert(c);
            DemoData.insertCharges(c);
            String suite = args.getString("suite");
            if ("profile".equals(suite)) result.putString("metrics", profile());
            else if ("artwork".equals(suite)) artwork();
            else if ("disabled".equals(suite)) {
                open(Prefs.THEME_GTR, SharedMotionController.Mode.FULL);
                ui(() -> { tap(1); check(field("navigationAnimator") == null, "system scale zero"); return true; });
                settled(1);
                close();
            } else exercise();
            result.putString("result", "PASS");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("failure", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
