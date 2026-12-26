package sim;
import android.graphics.drawable.*; import android.view.*; import android.widget.*; import java.nio.file.*; import java.util.*; import java.util.regex.*;
/** Turns the views of the page on top into a web page, so it can be looked at. */
public final class Look {
    static final Map<String, Integer> all = new HashMap<>();
    public static int color(String pack, int id) {
        try {
            String name = null; for (java.lang.reflect.Field f : Class.forName(pack + ".R$color").getFields()) if (f.getInt(null) == id) name = f.getName();
            if (name == null) return id; String key = pack + name + Sim.night; Integer c = all.get(key);
            if (c == null) { String root = System.getProperty("app", ".") + "/" + (pack.endsWith(".lock") ? "lock" : "android") + "/res/"; for (String dir : new String[]{"values", Sim.night ? "values-night" : "values"}) { Matcher m = Pattern.compile("name=\"" + name + "\">#([0-9A-Fa-f]{6})").matcher(new String(Files.readAllBytes(Paths.get(root + dir + "/colors.xml")))); if (m.find()) c = 0xff000000 | Integer.parseInt(m.group(1), 16); } all.put(key, c); }
            return c;
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    static String css(int c) { return c == 0 ? "transparent" : String.format("#%06x", c & 0xffffff); }
    static String box(Drawable d) { if (d instanceof RippleDrawable) d = ((RippleDrawable) d).in; if (!(d instanceof GradientDrawable)) return ""; GradientDrawable g = (GradientDrawable) d; return "background:" + css(g.fill) + ";" + (g.wide > 0 ? "box-shadow:inset 0 0 0 " + g.wide / 2.0 + "px " + css(g.line) + ";" : "") + "border-radius:" + (g.shape == 1 ? "50%" : g.round / 2 + "px") + ";"; }
    static String size(int v, String what, boolean along) { return v == -1 ? (along ? "flex:1 1 0;" : "align-self:stretch;" ) : v == -2 ? "" : what + ":" + v / 2.0 + "px;flex:none;"; }
    static String html(View v, boolean inRow, boolean fill) {
        if (v.visibility == 8) return "";
        StringBuilder s = new StringBuilder("box-sizing:border-box;").append(box(v.back)); if (v.ground != 0) s.append("background:").append(css(v.ground)).append(';'); if (fill) s.append("flex:1 0 auto;");
        s.append("padding:").append(v.pad[1] / 2.0).append("px ").append(v.pad[2] / 2.0).append("px ").append(v.pad[3] / 2.0).append("px ").append(v.pad[0] / 2.0).append("px;"); if (v.minH > 0) s.append("min-height:").append(v.minH / 2.0).append("px;");
        ViewGroup.LayoutParams p = v.lay;
        if (p != null) { if (p.weight > 0) s.append("flex:").append(p.weight).append(" 1 ").append(inRow ? "0" : p.h / 2.0 + "px").append(";min-width:0;"); else s.append(size(p.w, "width", inRow)).append(size(p.h, "height", !inRow)); if (p instanceof ViewGroup.MarginLayoutParams) { ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) p; s.append("margin:").append(m.topMargin / 2.0).append("px ").append(m.rightMargin / 2.0).append("px ").append(m.bottomMargin / 2.0).append("px ").append(m.leftMargin / 2.0).append("px;"); } }
        if (v instanceof TextView) { TextView t = (TextView) v; boolean mid = (t.gravity & 0x11) == 0x11, up = (t.gravity & 0x10) == 0x10; s.append("font-size:").append(t.size).append("px;line-height:1.36;white-space:pre-wrap;color:").append(css(t.color)).append(';').append(t.bold ? "font-weight:700;" : "").append(mid ? "display:flex;align-items:center;justify-content:center;text-align:center;" : up ? "display:flex;align-items:center;" : ""); return "<div style=\"" + s + "\"><span>" + t.text.replace("&", "&amp;").replace("<", "&lt;") + "</span></div>"; }
        if (v instanceof ImageView) return "<div class=icon style=\"" + s + "\"></div>";
        if (v instanceof LinearLayout) { LinearLayout l = (LinearLayout) v; s.append("display:flex;flex-direction:").append(l.way == 1 ? "column;" : "row;").append((l.gravity & 0x10) == 0x10 && l.way == 0 ? "align-items:center;" : ""); }
        else if (v instanceof ScrollView) s.append("min-height:100vh;display:flex;flex-direction:column;");
        StringBuilder in = new StringBuilder(); boolean row = v instanceof LinearLayout && ((LinearLayout) v).way == 0; if (v instanceof ViewGroup) for (View k : ((ViewGroup) v).kids) in.append(html(k, row, v instanceof ScrollView));
        return "<div style=\"" + s + "\">" + in + "</div>";
    }
    /** Writes what is on the screen now. */
    public static void save(String name) throws Exception { View on = Sim.window != null ? ((ViewGroup) Sim.window).getChildAt(0) : ((android.app.Activity) Sim.top()).content; Files.write(Paths.get(System.getProperty("looks", "."), "look_" + name + ".html"), ("<!doctype html><meta charset=utf-8><style>*{margin:0}body{font-family:Roboto,'Noto Sans','Noto Sans Bengali',sans-serif;background:" + (Sim.night ? "#171219" : "#fbf6f9") + "}.icon{background:#5b6b8c;border-radius:10px}</style>" + html(on, false, false)).getBytes("UTF-8")); }
}
