import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
import java.util.*;

/**
 * A few methods in Kotlin's library use a kind of lambda that Android cannot run. Android's own build tools rewrite them;
 * this build uses simpler tools, so those methods are switched off. The build stops if the app needs one of them.
 * Usage: OldLambdas <folder of classes>...
 */
public class OldLambdas {
    public static void main(String[] a) throws Exception {
        Set<String> off = new HashSet<>();
        List<Path> all = new ArrayList<>();
        for (String d : a) try (var s = Files.walk(Path.of(d))) { s.filter(p -> p.toString().endsWith(".class")).forEach(all::add); }
        Map<Path, ClassNode> nodes = new LinkedHashMap<>();
        for (Path p : all) { ClassNode n = new ClassNode(); new ClassReader(Files.readAllBytes(p)).accept(n, 0); nodes.put(p, n); }
        for (var e : nodes.entrySet()) {
            ClassNode n = e.getValue(); boolean changed = false;
            for (MethodNode m : n.methods) {
                boolean uses = false;
                for (AbstractInsnNode i : m.instructions) if (i instanceof InvokeDynamicInsnNode) uses = true;
                if (!uses) continue;
                off.add(n.name + "." + m.name + m.desc); changed = true;
                m.instructions.clear(); m.tryCatchBlocks.clear(); m.localVariables = null; m.visibleLocalVariableAnnotations = null;
                m.visitTypeInsn(Opcodes.NEW, "java/lang/UnsupportedOperationException"); m.visitInsn(Opcodes.DUP);
                m.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/UnsupportedOperationException", "<init>", "()V", false); m.visitInsn(Opcodes.ATHROW);
                m.maxStack = 2;
            }
            if (changed) { ClassWriter w = new ClassWriter(0); n.accept(w); Files.write(e.getKey(), w.toByteArray()); }
        }
        // A public facade such as ComparisonsKt inherits the methods of its parts, so calls are matched by name and shape.
        Set<String> shapes = new HashSet<>(); for (String s : off) shapes.add(s.substring(s.indexOf('.') + 1));
        boolean bad = false, more = true;
        while (more) {
            more = false;
            for (ClassNode n : nodes.values()) for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions)
                if (i instanceof MethodInsnNode c && shapes.contains(c.name + c.desc) && c.owner.startsWith("kotlin/")) {
                    if (n.name.startsWith("kotlin/")) more |= shapes.add(m.name + m.desc);   // the library calling itself
                    else { System.out.println("needed by " + n.name + "." + m.name + ": " + c.owner + "." + c.name); bad = true; }
                }
            if (bad) break;
        }
        System.out.println("switched off " + off.size() + " unused library methods");
        if (bad) System.exit(1);
    }
}
