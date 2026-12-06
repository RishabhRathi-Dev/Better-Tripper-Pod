# The host invokes only this framework/String/primitive facade through reflection.
-keep class dev.bettertripperpod.integration.EmbeddedRuntime { public *; }
# The host dispatches these manifest components by exact class name.
-keepnames class dev.bettertripperpod.** extends android.app.Activity
-keepnames class dev.bettertripperpod.** extends android.app.Service
-keep class androidx.core.app.CoreComponentFactory { public <init>(); public *; }
