package android.content;
public abstract class ContentProvider {
    public Context context; public final Context getContext() { return context; } public abstract boolean onCreate(); public android.os.Bundle call(String m, String a, android.os.Bundle b) { return null; }
    public abstract android.database.Cursor query(android.net.Uri u, String[] a, String b, String[] c, String d); public abstract String getType(android.net.Uri u); public abstract android.net.Uri insert(android.net.Uri u, ContentValues v); public abstract int delete(android.net.Uri u, String a, String[] b); public abstract int update(android.net.Uri u, ContentValues v, String a, String[] b);
}
