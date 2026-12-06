import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.*;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.*;
import com.android.tools.smali.dexlib2.immutable.*;
import com.android.tools.smali.dexlib2.immutable.reference.*;
import java.io.File;
import java.nio.file.*;
import java.util.*;

/** Two reviewed method edits; preserve original runnable/executor and all routing instructions. */
public final class InjectBridge {
    static final String HELPER = "Ldev/bettertripperpod/bridge/NativeTurnBridge;";
    // GoogleMapsApplication -> jsr -> jkg -> jkl. onCreate is FINAL in jkl;
    // edit that existing method, never add an overriding method to the leaf.
    static final String APP = "Ljkl;";
    static int publishers, applications;

    static BuilderInstruction35c call(String name, String argument, int register) {
        if (register < 0 || register > 15) throw new IllegalArgumentException("Register outside known profile");
        return new BuilderInstruction35c(Opcode.INVOKE_STATIC, 1, register, 0, 0, 0, 0,
            new ImmutableMethodReference(HELPER, name, List.of(argument), "V"));
    }

    static Method copy(Method method, MethodImplementation implementation) {
        return new ImmutableMethod(method.getDefiningClass(), method.getName(), method.getParameters(),
            method.getReturnType(), method.getAccessFlags(), method.getAnnotations(), method.getHiddenApiRestrictions(), implementation);
    }

    static ClassDef patch(ClassDef cls) {
        boolean isPublisher = cls.getType().equals("Lbcpt;"), isApp = cls.getType().equals(APP);
        if (!isPublisher && !isApp) return cls;
        ArrayList<Method> methods = new ArrayList<>();
        boolean foundOnCreate = false;
        for (Method method : cls.getMethods()) {
            MethodImplementation old = method.getImplementation();
            if (old != null) for (Instruction instruction : old.getInstructions()) {
                if (instruction instanceof ReferenceInstruction ref && ref.getReference() instanceof MethodReference called
                        && called.getDefiningClass().equals(HELPER)) {
                    throw new IllegalArgumentException("Refusing already patched APK");
                }
            }
            if (isPublisher && method.getName().equals("e") && method.getParameterTypes().equals(List.of("Lbcpd;"))
                    && method.getReturnType().equals("V")) {
                if (old == null || AccessFlags.STATIC.isSet(method.getAccessFlags())) throw new IllegalArgumentException("Publisher profile changed");
                ArrayList<Instruction> body = new ArrayList<>(); old.getInstructions().forEach(body::add);
                if (old.getRegisterCount() != 5 || body.size() != 7 || !old.getTryBlocks().isEmpty()
                        || body.get(0).getOpcode() != Opcode.NEW_INSTANCE
                        || ((OneRegisterInstruction) body.get(0)).getRegisterA() != 0
                        || !((ReferenceInstruction) body.get(0)).getReference().toString().equals("Lbcen;")
                        || body.get(1).getOpcode() != Opcode.CONST_4 || ((OneRegisterInstruction) body.get(1)).getRegisterA() != 1
                        || ((NarrowLiteralInstruction) body.get(1)).getNarrowLiteral() != 7
                        || body.get(2).getOpcode() != Opcode.CONST_4 || ((OneRegisterInstruction) body.get(2)).getRegisterA() != 2
                        || ((NarrowLiteralInstruction) body.get(2)).getNarrowLiteral() != 0
                        || body.get(3).getOpcode() != Opcode.INVOKE_DIRECT
                        || !((ReferenceInstruction) body.get(3)).getReference().toString().equals("Lbcen;-><init>(Ljava/lang/Object;Ljava/lang/Object;I[B)V")
                        || body.get(4).getOpcode() != Opcode.IGET_OBJECT
                        || ((TwoRegisterInstruction) body.get(4)).getRegisterA() != 4 || ((TwoRegisterInstruction) body.get(4)).getRegisterB() != 3
                        || !((ReferenceInstruction) body.get(4)).getReference().toString().equals("Lbcpt;->d:Ljava/util/concurrent/Executor;")
                        || body.get(5).getOpcode() != Opcode.INVOKE_INTERFACE
                        || !((ReferenceInstruction) body.get(5)).getReference().toString().equals("Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V")
                        || body.get(6).getOpcode() != Opcode.RETURN_VOID)
                    throw new IllegalArgumentException("Publisher body fingerprint mismatch");
                FiveRegisterInstruction constructor = (FiveRegisterInstruction) body.get(3), execute = (FiveRegisterInstruction) body.get(5);
                if (constructor.getRegisterCount() != 5 || constructor.getRegisterC() != 0 || constructor.getRegisterD() != 3
                        || constructor.getRegisterE() != 4 || constructor.getRegisterF() != 1 || constructor.getRegisterG() != 2
                        || execute.getRegisterCount() != 2 || execute.getRegisterC() != 4 || execute.getRegisterD() != 0)
                    throw new IllegalArgumentException("Publisher register fingerprint mismatch");
                MutableMethodImplementation changed = new MutableMethodImplementation(old);
                changed.replaceInstruction(5, new BuilderInstruction35c(Opcode.INVOKE_STATIC, 3, 4, 0, 1, 0, 0,
                    new ImmutableMethodReference(HELPER, "dispatch", List.of("Ljava/util/concurrent/Executor;", "Ljava/lang/Runnable;", "Ljava/lang/Object;"), "V")));
                // p1(v4) is overwritten by iget-object. v1's integer has already been
                // consumed by the original constructor and is dead thereafter.
                changed.addInstruction(4, new BuilderInstruction12x(Opcode.MOVE_OBJECT, 1, 4));
                methods.add(copy(method, changed));
                publishers++;
            } else if (isApp && method.getName().equals("onCreate") && method.getParameterTypes().isEmpty()
                    && method.getReturnType().equals("V")) {
                if (old == null || AccessFlags.STATIC.isSet(method.getAccessFlags())) throw new IllegalArgumentException("Application profile changed");
                MutableMethodImplementation changed = new MutableMethodImplementation(old);
                changed.addInstruction(0, call("init", "Landroid/content/Context;", old.getRegisterCount() - 1));
                methods.add(copy(method, changed));
                foundOnCreate = true;
            } else methods.add(method);
        }
        if (isApp) {
            if (!foundOnCreate) {
                throw new IllegalArgumentException("Expected the existing final application onCreate");
            }
            applications++;
        }
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(), cls.getSuperclass(), cls.getInterfaces(),
            cls.getSourceFile(), cls.getAnnotations(), cls.getFields(), methods);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected baseline.apk output-directory helper.dex");
        Path output = Path.of(args[1]);
        Files.createDirectories(output);
        var container = DexFileFactory.loadDexContainer(new File(args[0]), null);
        Set<String> classNames = new HashSet<>();
        for (String entry : container.getDexEntryNames()) {
            for (ClassDef cls : container.getEntry(entry).getDexFile().getClasses()) {
                if (!classNames.add(cls.getType())) throw new IllegalArgumentException("Duplicate baseline class " + cls.getType());
            }
        }
        int originalCount = classNames.size();
        var helper = DexFileFactory.loadDexFile(new File(args[2]), null);
        for (ClassDef cls : helper.getClasses()) {
            if (!classNames.add(cls.getType())) throw new IllegalArgumentException("Helper class collision " + cls.getType());
        }
        System.out.println("Retaining " + originalCount + " baseline classes; " + helper.getClasses().size() + " disjoint helper classes.");
        Map<String, DexFile> changed = new LinkedHashMap<>();
        for (String entry : container.getDexEntryNames()) {
            var dex = container.getEntry(entry).getDexFile();
            boolean containsTarget = dex.getClasses().stream().anyMatch(cls -> cls.getType().equals(APP) || cls.getType().equals("Lbcpt;"));
            if (!containsTarget) continue;
            ArrayList<ClassDef> classes = new ArrayList<>();
            for (ClassDef cls : dex.getClasses()) classes.add(patch(cls));
            changed.put(Path.of(entry).getFileName().toString(), new ImmutableDexFile(dex.getOpcodes(), classes));
        }
        if (publishers != 1 || applications != 1) throw new IllegalArgumentException("Expected exactly one publisher and application");
        for (var entry : changed.entrySet()) {
            DexFileFactory.writeDexFile(output.resolve(entry.getKey()).toString(), entry.getValue());
            System.out.println("PATCHED " + entry.getKey());
        }
        System.out.println("One publisher hook and one application initializer inserted.");
    }
}
