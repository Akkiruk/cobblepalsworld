package cobblepals.gradle;

import kotlin.Metadata;
import kotlin.metadata.KmFunction;
import kotlin.metadata.KmProperty;
import kotlin.metadata.jvm.JvmExtensionsKt;
import kotlin.metadata.jvm.JvmMetadataUtil;
import kotlin.metadata.jvm.JvmMethodSignature;
import kotlin.metadata.jvm.KotlinClassMetadata;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

// Loom remaps the types inside @kotlin.Metadata but leaves overridden Minecraft methods under their
// yarn names, so the metadata points at methods that don't exist in the shipped jar. Decompilers
// (and CurseForge's scanner) choke on that. This renames them to whatever the method is really called.
public final class KotlinMetadataFix {
    private static final String META = "Lkotlin/Metadata;";

    public static String fix(File devJar, File jar) throws IOException {
        Map<String, List<String>> devMethods = new HashMap<>();
        try (ZipFile zip = new ZipFile(devJar)) {
            var it = zip.entries();
            while (it.hasMoreElements()) {
                ZipEntry e = it.nextElement();
                if (!e.getName().endsWith(".class")) continue;
                ClassNode node = new ClassNode();
                try (InputStream in = zip.getInputStream(e)) {
                    new ClassReader(in).accept(node, ClassReader.SKIP_CODE);
                }
                devMethods.put(e.getName(), node.methods.stream().map(m -> m.name).toList());
            }
        }

        Map<String, byte[]> entries = new LinkedHashMap<>();
        Map<String, Long> times = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(jar)) {
            var it = zip.entries();
            while (it.hasMoreElements()) {
                ZipEntry e = it.nextElement();
                try (InputStream in = zip.getInputStream(e)) {
                    entries.put(e.getName(), in.readAllBytes());
                }
                times.put(e.getName(), e.getTime());
            }
        }

        int renamed = 0;
        List<String> stripped = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (!e.getKey().endsWith(".class")) continue;
            ClassNode node = new ClassNode();
            new ClassReader(e.getValue()).accept(node, 0);
            AnnotationNode ann = metadataOf(node);
            if (ann == null) continue;

            int[] result = fixClass(node, ann, devMethods.get(e.getKey()));
            if (result == null) continue;
            if (result[0] < 0) {
                node.visibleAnnotations.remove(ann);
                stripped.add(node.name);
            } else {
                renamed += result[0];
            }
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            e.setValue(writer.toByteArray());
        }

        if (renamed == 0 && stripped.isEmpty()) return "kotlin metadata ok";

        File tmp = new File(jar.getPath() + ".tmp");
        try (OutputStream file = Files.newOutputStream(tmp.toPath()); ZipOutputStream out = new ZipOutputStream(file)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                entry.setTime(times.get(e.getKey()));
                out.putNextEntry(entry);
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        Files.move(tmp.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING);
        String msg = "kotlin metadata: renamed " + renamed + " stale method names";
        if (!stripped.isEmpty()) msg += ", dropped metadata on " + stripped;
        return msg;
    }

    private static AnnotationNode metadataOf(ClassNode node) {
        if (node.visibleAnnotations == null) return null;
        for (AnnotationNode a : node.visibleAnnotations) if (META.equals(a.desc)) return a;
        return null;
    }

    // null = nothing to do, {-1} = couldn't work it out, otherwise {renamed}
    private static int[] fixClass(ClassNode node, AnnotationNode ann, List<String> devNames) {
        KotlinClassMetadata parsed = KotlinClassMetadata.readStrict(toMetadata(ann));
        if (!(parsed instanceof KotlinClassMetadata.Class cls)) return null;
        List<KmFunction> functions = cls.getKmClass().getFunctions();

        Set<String> real = new HashSet<>();
        for (MethodNode m : node.methods) real.add(m.name + m.desc);
        Set<String> claimed = new HashSet<>();
        for (KmProperty prop : cls.getKmClass().getProperties()) {
            JvmMethodSignature get = JvmExtensionsKt.getGetterSignature(prop);
            JvmMethodSignature set = JvmExtensionsKt.getSetterSignature(prop);
            if (get != null) claimed.add(get.getName() + get.getDescriptor());
            if (set != null) claimed.add(set.getName() + set.getDescriptor());
        }
        List<KmFunction> stale = new ArrayList<>();
        for (KmFunction fn : functions) {
            JvmMethodSignature sig = JvmExtensionsKt.getSignature(fn);
            if (sig == null) continue;
            if (real.contains(sig.getName() + sig.getDescriptor())) claimed.add(sig.getName() + sig.getDescriptor());
            else stale.add(fn);
        }
        if (stale.isEmpty()) return null;

        // remapping keeps methods in order, so the dev jar's method at the same index tells us the old name
        if (devNames == null || devNames.size() != node.methods.size()) return new int[]{-1};
        for (KmFunction fn : stale) {
            JvmMethodSignature sig = JvmExtensionsKt.getSignature(fn);
            MethodNode match = null;
            int found = 0;
            for (int i = 0; i < node.methods.size(); i++) {
                MethodNode m = node.methods.get(i);
                if (devNames.get(i).equals(sig.getName()) && m.desc.equals(sig.getDescriptor()) && !claimed.contains(m.name + m.desc)) {
                    match = m;
                    found++;
                }
            }
            if (found != 1) {
                System.out.println("  " + node.name + ": " + sig.getName() + sig.getDescriptor() + " has " + found + " candidates");
                return new int[]{-1};
            }
            claimed.add(match.name + match.desc);
            if (fn.getName().equals(sig.getName())) fn.setName(match.name);
            JvmExtensionsKt.setSignature(fn, new JvmMethodSignature(match.name, match.desc));
        }

        Metadata written = cls.write();
        ann.values = List.of(
                "k", written.k(),
                "mv", ints(written.mv()),
                "d1", List.of(written.d1()),
                "d2", List.of(written.d2()),
                "xi", written.xi()
        );
        if (!written.xs().isEmpty()) addValue(ann, "xs", written.xs());
        if (!written.pn().isEmpty()) addValue(ann, "pn", written.pn());
        return new int[]{stale.size()};
    }

    private static void addValue(AnnotationNode ann, String key, Object value) {
        List<Object> values = new ArrayList<>(ann.values);
        values.add(key);
        values.add(value);
        ann.values = values;
    }

    @SuppressWarnings("unchecked")
    private static Metadata toMetadata(AnnotationNode ann) {
        Integer k = null, xi = null;
        int[] mv = null;
        String[] d1 = null, d2 = null;
        String xs = null, pn = null;
        for (int i = 0; i < ann.values.size(); i += 2) {
            String key = (String) ann.values.get(i);
            Object v = ann.values.get(i + 1);
            switch (key) {
                case "k" -> k = (Integer) v;
                case "xi" -> xi = (Integer) v;
                case "mv" -> mv = ((List<Integer>) v).stream().mapToInt(Integer::intValue).toArray();
                case "d1" -> d1 = ((List<String>) v).toArray(new String[0]);
                case "d2" -> d2 = ((List<String>) v).toArray(new String[0]);
                case "xs" -> xs = (String) v;
                case "pn" -> pn = (String) v;
                default -> { }
            }
        }
        return JvmMetadataUtil.Metadata(k, mv, d1, d2, xs, pn, xi);
    }

    private static List<Integer> ints(int[] a) {
        List<Integer> out = new ArrayList<>(a.length);
        for (int i : a) out.add(i);
        return out;
    }
}
