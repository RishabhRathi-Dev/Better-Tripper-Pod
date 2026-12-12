import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.iface.*;
import java.io.File;
import java.util.*;

/** Reject missing reflection entrypoints before the payload can be installed. */
public final class InspectPayload {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("Expected payload APK and component class names");
        var dex = DexFileFactory.loadDexContainer(new File(args[0]), null);
        Map<String, ClassDef> classes = new HashMap<>();
        for (String entry : dex.getDexEntryNames()) for (ClassDef cls : dex.getEntry(entry).getDexFile().getClasses()) {
            if (classes.put(cls.getType(), cls) != null) throw new IllegalArgumentException("Duplicate payload class " + cls.getType());
            if (cls.getType().startsWith("Ldev/bettertripperpod/host/") || cls.getType().startsWith("Ldev/bettertripperpod/bridge/"))
                throw new IllegalArgumentException("Host boundary class duplicated inside payload");
        }
        for (int i = 1; i < args.length; i++) {
            if (!classes.containsKey("L" + args[i].replace('.', '/') + ";")) throw new IllegalArgumentException("Missing component " + args[i]);
        }
        ClassDef facade = classes.get("Ldev/bettertripperpod/integration/EmbeddedRuntime;");
        if (facade == null) throw new IllegalArgumentException("Missing unrenamed EmbeddedRuntime facade");
        Map<String, List<String>> required = Map.of("install", List.of("Landroid/app/Application;"),
            "onSnapshot", List.of("Ljava/lang/String;", "J"), "isInterested", List.of(),
            "onHostResumed", List.of("Landroid/app/Activity;"));
        for (var spec : required.entrySet()) {
            int count = 0;
            for (Method method : facade.getMethods()) {
                if (method.getName().equals(spec.getKey()) && method.getParameterTypes().equals(spec.getValue())
                    && method.getReturnType().equals(spec.getKey().equals("isInterested") ? "Z" : "V")
                    && AccessFlags.PUBLIC.isSet(method.getAccessFlags()) && AccessFlags.STATIC.isSet(method.getAccessFlags())) count++;
            }
            if (count != 1) throw new IllegalArgumentException("Missing exact static facade method " + spec.getKey());
        }
        if (!classes.containsKey("Landroidx/core/app/CoreComponentFactory;")) throw new IllegalArgumentException("Payload component factory missing");
        System.out.println("Verified " + classes.size() + " isolated payload classes and all public reflection/component entrypoints.");
    }
}
