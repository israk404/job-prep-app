package com.israk.jobprep.lock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The lock's own page. It works even if Job Prep does not. */
public class MainActivity extends Activity {
    private LinearLayout page;

    @Override protected void onCreate(Bundle state) {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        setTheme(night ? android.R.style.Theme_DeviceDefault_NoActionBar : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        super.onCreate(state); Lock.guardAgainstMistakes(getApplicationContext());
        int ground = getColor(R.color.ground); getWindow().setStatusBarColor(ground); getWindow().setNavigationBarColor(ground);
        getWindow().getDecorView().setSystemUiVisibility(night ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | 0x10);
        page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL); page.setPadding(dp(20), dp(28), dp(20), dp(24));
        ScrollView all = new ScrollView(this); all.setBackgroundColor(ground); all.addView(page); setContentView(all);
    }

    @Override protected void onResume() { super.onResume(); Lock.apply(this); draw(); }

    private void draw() {
        page.removeAllViews();
        final Terms t = Lock.terms(this); long now = System.currentTimeMillis(); boolean owner = Lock.owner(this);
        text("Job Prep Lock", 26, true, R.color.ink, 0);
        if (!owner) {
            text("The strong lock is not set up on this phone.", 18, true, R.color.ink, 18);
            text("It is set up once with your PC: open “START strong lock”. If you do not want it, uninstall this app like any other.", 16, false, R.color.soft, 8);
        } else if (!t.on(now)) {
            text("The strong lock is off.", 18, true, R.color.ink, 18);
            text("You start it in Job Prep, under Rules, Strong lock.", 16, false, R.color.soft, 8);
            button("Open Job Prep", true, 22, new Runnable() { public void run() { open(); } });
            button("Remove it from this phone", false, 10, new Runnable() { public void run() { ask("Remove the strong lock?", "To use it again you need your PC once more.", "Remove", new Runnable() { public void run() { Lock.remove(MainActivity.this); draw(); } }); } });
        } else {
            text((t.exit > 0 ? "It ends " : "On until ") + day(t.end()), 18, true, R.color.ink, 18);
            text("Until then Job Prep cannot be deleted, stopped or cleared, and a rule becomes easier only after 24 hours. Calls and messages always work.", 16, false, R.color.soft, 8);
            if (Lock.closed(this)) text("Job Prep is not answering, so your chosen apps are closed. Open Job Prep, and they open again.", 16, false, R.color.accent, 14);
            button("Open Job Prep", true, 22, new Runnable() { public void run() { open(); } });
            if (t.exit > 0) button("Stay locked", false, 10, new Runnable() { public void run() { Terms x = Lock.terms(MainActivity.this); x.stay(); Lock.save(MainActivity.this, x); draw(); } });
            else button("Switch off (24 hours to wait)", false, 10, new Runnable() { public void run() { ask("Switch the strong lock off?", "It ends 24 hours from now. You can still change your mind until then.", "Switch off", new Runnable() { public void run() { Terms x = Lock.terms(MainActivity.this); x.leave(System.currentTimeMillis()); Lock.save(MainActivity.this, x); Lock.apply(MainActivity.this); draw(); } }); } });
            text("With your PC you can also end it at once: open “REMOVE strong lock”.", 15, false, R.color.soft, 18);
        }
    }

    private String day(long at) { return new SimpleDateFormat("EEEE, d MMMM, h:mm a", Locale.ENGLISH).format(new Date(at)); }
    private void open() { Intent i = getPackageManager().getLaunchIntentForPackage(Lock.JOB_PREP); if (i != null) startActivity(i); }
    private void ask(String title, String words, String yes, final Runnable run) { new AlertDialog.Builder(this).setTitle(title).setMessage(words).setPositiveButton(yes, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { run.run(); } }).setNegativeButton("Cancel", null).show(); }

    private int dp(int n) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n, getResources().getDisplayMetrics()); }
    private TextView text(String s, int size, boolean bold, int color, int top) {
        TextView v = new TextView(this); v.setText(s); v.setTextSize(size); v.setTextColor(getColor(color)); v.setLineSpacing(0, 1.15f); if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); p.topMargin = dp(top); page.addView(v, p); return v;
    }
    private void button(String s, boolean main, int top, final Runnable run) {
        TextView v = text(s, 16, true, main ? R.color.on : R.color.accent, top); v.setGravity(Gravity.CENTER); v.setMinHeight(dp(50)); v.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable b = new GradientDrawable(); b.setCornerRadius(dp(12)); b.setColor(main ? getColor(R.color.accent) : Color.TRANSPARENT); b.setStroke(dp(1) + 1, getColor(main ? R.color.accent : R.color.rule)); v.setBackground(b);
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { run.run(); } });
    }
}
