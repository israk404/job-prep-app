package android.database.sqlite;
import java.lang.reflect.Proxy;
import java.sql.*;
import java.util.*;
import android.database.Cursor;
import android.database.DatabaseErrorHandler;
/** Behaves like Android's class where the app depends on it: text values, one connection, a failed inner transaction undoes the outer one. */
public final class SQLiteDatabase {
    public interface CursorFactory {}
    final Connection c; final DatabaseErrorHandler handler; final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
    int depth; boolean broken; final ArrayDeque<boolean[]> marks = new ArrayDeque<>(); boolean closed; public static int opened, closedCount;
    SQLiteDatabase(Connection c, DatabaseErrorHandler h) { this.c = c; handler = h; }
    public static SQLiteDatabase openOrCreateDatabase(String path, CursorFactory f, DatabaseErrorHandler h) {
        try {
            Connection c = DriverManager.getConnection("jdbc:sqlite:" + path); SQLiteDatabase d = new SQLiteDatabase(c, h); opened++;
            for (int i = 0; ; i++) try (java.sql.Statement s = c.createStatement()) {
                // Android sets the journal and writes its locale table while opening, so a damaged header shows here.
                s.execute("PRAGMA journal_mode = TRUNCATE"); s.execute("CREATE TABLE IF NOT EXISTS android_metadata (locale TEXT)"); return d;
            } catch (java.sql.SQLException e) {
                RuntimeException x = d.wrapQuiet(e);
                if (x instanceof SQLiteDatabaseCorruptException && i == 0) { h.onCorruption(null); continue; }
                c.close(); throw x;
            }
        } catch (java.sql.SQLException e) { throw new SQLiteException(e.getMessage(), e); }
    }
    RuntimeException wrapQuiet(java.sql.SQLException e) {
        int code = e.getErrorCode() & 0xff; String m = String.valueOf(e.getMessage());
        return code == 11 || code == 26 || m.contains("CORRUPT") || m.contains("NOTADB") ? new SQLiteDatabaseCorruptException(m, e) : new SQLiteException(m, e);
    }
    RuntimeException wrap(java.sql.SQLException e) { RuntimeException x = wrapQuiet(e); if (x instanceof SQLiteDatabaseCorruptException) handler.onCorruption(null); return x; }
    PreparedStatement prepare(String sql) { if (closed) throw new IllegalStateException("attempt to re-open an already-closed object"); try { return c.prepareStatement(sql); } catch (java.sql.SQLException e) { throw wrap(e); } }
    public void disableWriteAheadLogging() {}
    public void execSQL(String sql) { execSQL(sql, new Object[0]); }
    public void execSQL(String sql, Object[] a) {
        lock.lock();
        try (PreparedStatement p = prepare(sql)) {
            for (int i = 0; i < a.length; i++) { Object v = a[i]; if (v == null) p.setObject(i + 1, null); else if (v instanceof Double || v instanceof Float) p.setDouble(i + 1, ((Number) v).doubleValue()); else if (v instanceof Number) p.setLong(i + 1, ((Number) v).longValue()); else if (v instanceof Boolean) p.setLong(i + 1, (Boolean) v ? 1 : 0); else p.setString(i + 1, v.toString()); }
            p.execute();
        } catch (java.sql.SQLException e) { throw wrap(e); } finally { lock.unlock(); }
    }
    public Cursor rawQuery(String sql, String[] a) {
        lock.lock();
        try (PreparedStatement p = prepare(sql)) {
            if (a != null) for (int i = 0; i < a.length; i++) { if (a[i] == null) throw new IllegalArgumentException("the bind value at index " + (i + 1) + " is null"); p.setString(i + 1, a[i]); }
            List<Object[]> rows = new ArrayList<>(); 
            try (ResultSet r = p.executeQuery()) { int n = r.getMetaData().getColumnCount(); long size = 0; while (r.next()) { Object[] o = new Object[n]; long row = 0; for (int i = 0; i < n; i++) { o[i] = r.getObject(i + 1); if (o[i] instanceof String) row += ((String) o[i]).getBytes("UTF-8").length; } if (row > 1_900_000) throw new SQLiteException("Row too big to fit into CursorWindow", null); rows.add(o); } }
            int[] at = { -1 };
            return (Cursor) Proxy.newProxyInstance(SQLiteDatabase.class.getClassLoader(), new Class<?>[] { Cursor.class }, (x, m, b) -> {
                switch (m.getName()) {
                    case "getCount": return rows.size(); case "moveToNext": return ++at[0] < rows.size(); case "moveToFirst": at[0] = 0; return !rows.isEmpty(); case "close": return null;
                    case "isNull": return rows.get(at[0])[(Integer) b[0]] == null;
                    case "getString": { Object v = rows.get(at[0])[(Integer) b[0]]; return v == null ? null : v.toString(); }
                    case "getLong": { Object v = rows.get(at[0])[(Integer) b[0]]; return v == null ? 0L : v instanceof Number ? ((Number) v).longValue() : (long) lead(v.toString()); }
                    case "getDouble": { Object v = rows.get(at[0])[(Integer) b[0]]; return v == null ? 0.0 : v instanceof Number ? ((Number) v).doubleValue() : lead(v.toString()); }
                    default: throw new UnsupportedOperationException(m.getName());
                }
            });
        } catch (java.sql.SQLException e) { throw wrap(e); } catch (java.io.UnsupportedEncodingException e) { throw new RuntimeException(e); } finally { lock.unlock(); }
    }
    static double lead(String s) { java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*[-+]?\\d+(\\.\\d+)?").matcher(s); return m.find() ? Double.parseDouble(m.group().trim()) : 0; }
    public SQLiteStatement compileStatement(String sql) { return new SQLiteStatement(this, sql); }
    public void beginTransaction() { lock.lock(); if (marks.isEmpty()) { execSQL("BEGIN EXCLUSIVE"); broken = false; } marks.push(new boolean[1]); }
    public void setTransactionSuccessful() { marks.peek()[0] = true; }
    public void endTransaction() { try { if (!marks.pop()[0]) broken = true; if (marks.isEmpty()) execSQL(broken ? "ROLLBACK" : "COMMIT"); } finally { lock.unlock(); } }
    public void close() { closed = true; closedCount++; try { c.close(); } catch (java.sql.SQLException e) { throw wrap(e); } }
}
