package android.database.sqlite;
import java.sql.*;
public final class SQLiteStatement implements java.io.Closeable {
    final SQLiteDatabase db; final PreparedStatement p;
    SQLiteStatement(SQLiteDatabase db, String sql) { this.db = db; p = db.prepare(sql); }
    private interface Work { void run() throws java.sql.SQLException; }
    private void go(Work w) { try { w.run(); } catch (java.sql.SQLException e) { throw db.wrap(e); } }
    public void bindNull(int i) { go(() -> p.setObject(i, null)); }
    public void bindLong(int i, long v) { go(() -> p.setLong(i, v)); }
    public void bindDouble(int i, double v) { go(() -> p.setDouble(i, v)); }
    public void bindString(int i, String v) { if (v == null) throw new IllegalArgumentException("the bind value at index " + i + " is null"); go(() -> p.setString(i, v)); }
    public long executeInsert() { long[] id = new long[1]; go(() -> { p.executeUpdate(); try (ResultSet r = db.c.createStatement().executeQuery("SELECT last_insert_rowid()")) { r.next(); id[0] = r.getLong(1); } }); return id[0]; }
    public void close() { go(p::close); }
}
