import java.io.*; import java.nio.file.*; import java.util.*; import java.util.jar.*; import org.objectweb.asm.*;
/** Turns the empty Android library into one whose methods do nothing instead of failing. Builders give themselves back. Also redirects the clock of app classes to the pretend phone. */
public class Soften {
    static byte[] soft(byte[] in) {
        ClassReader r = new ClassReader(in); ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); final String[] owner = {null};
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public void visit(int v, int a, String n, String s, String sup, String[] i) { owner[0] = n; super.visit(50, a, n, s, sup, i); }
            @Override public MethodVisitor visitMethod(final int access, final String name, final String desc, String sig, String[] ex) {
                final MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                return new MethodVisitor(Opcodes.ASM9, m) {
                    boolean skip;
                    @Override public void visitTypeInsn(int op, String t) { if (op == Opcodes.NEW && t.equals("java/lang/RuntimeException")) { skip = true; give(); } else if (!skip) super.visitTypeInsn(op, t); }
                    void give() {
                        Type t = Type.getReturnType(desc);
                        switch (t.getSort()) {
                            case Type.VOID: m.visitInsn(Opcodes.RETURN); break;
                            case Type.LONG: m.visitInsn(Opcodes.LCONST_0); m.visitInsn(Opcodes.LRETURN); break;
                            case Type.FLOAT: m.visitInsn(Opcodes.FCONST_0); m.visitInsn(Opcodes.FRETURN); break;
                            case Type.DOUBLE: m.visitInsn(Opcodes.DCONST_0); m.visitInsn(Opcodes.DRETURN); break;
                            case Type.OBJECT: case Type.ARRAY: if ((access & Opcodes.ACC_STATIC) == 0 && t.getSort() == Type.OBJECT && t.getInternalName().equals(owner[0])) m.visitVarInsn(Opcodes.ALOAD, 0); else m.visitInsn(Opcodes.ACONST_NULL); m.visitInsn(Opcodes.ARETURN); break;
                            default: m.visitInsn(Opcodes.ICONST_0); m.visitInsn(Opcodes.IRETURN);
                        }
                    }
                    @Override public void visitInsn(int op) { if (skip) { if (op == Opcodes.ATHROW) skip = false; } else super.visitInsn(op); }
                    @Override public void visitMethodInsn(int op, String o, String n, String d, boolean i) { if (!skip) super.visitMethodInsn(op, o, n, d, i); }
                    @Override public void visitLdcInsn(Object v) { if (!skip) super.visitLdcInsn(v); }
                    @Override public void visitFrame(int a, int b, Object[] c, int d, Object[] e) { }
                };
            }
        }, 0);
        return w.toByteArray();
    }
    /** The clock of the pretend phone in the place of the real one. */
    static byte[] clock(byte[] in) {
        ClassReader r = new ClassReader(in); ClassWriter w = new ClassWriter(0);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, sig, ex)) {
                    @Override public void visitMethodInsn(int op, String o, String n, String d, boolean i) {
                        if (op == Opcodes.INVOKESTATIC && (o.equals("java/lang/System") && n.equals("currentTimeMillis") || o.startsWith("java/time/") && n.equals("now") && d.startsWith("()"))) super.visitMethodInsn(op, "sim/Clock", o.equals("java/lang/System") ? "millis" : "now" + o.substring(10), d, false);
                        else super.visitMethodInsn(op, o, n, d, i);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }
    public static void main(String[] a) throws Exception {
        if (a[0].equals("jar")) {
            try (JarFile j = new JarFile(a[1])) { for (Enumeration<JarEntry> e = j.entries(); e.hasMoreElements(); ) { JarEntry x = e.nextElement(); if (!x.getName().endsWith(".class") || !x.getName().startsWith("android/")) continue; Path p = Paths.get(a[2], x.getName()); Files.createDirectories(p.getParent()); Files.write(p, soft(j.getInputStream(x).readAllBytes())); } }
        } else for (int k = 1; k < a.length - 1; k++) { final Path from = Paths.get(a[k]), to = Paths.get(a[a.length - 1]); Files.walk(from).filter(p -> p.toString().endsWith(".class")).forEach(p -> { try { Path q = to.resolve(from.relativize(p)); Files.createDirectories(q.getParent()); Files.write(q, clock(Files.readAllBytes(p))); } catch (IOException e) { throw new UncheckedIOException(e); } }); }
    }
}
