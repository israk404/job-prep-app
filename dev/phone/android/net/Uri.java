package android.net;
public class Uri { final String s; Uri(String s) { this.s = s; } public static Uri parse(String s) { return new Uri(s); } public String toString() { return s; } public String getScheme() { return s.split(":")[0]; } public String getHost() { return ""; } public String getPath() { return ""; } public static String encode(String s) { return s; } }
