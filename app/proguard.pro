-dontobfuscate

# Disable ServiceLoader reproducibility-breaking optimizations
-keep class kotlinx.coroutines.CoroutineExceptionHandler
-keep class kotlinx.coroutines.internal.MainDispatcherFactory

-dontwarn kotlinx.serialization.KSerializer
-dontwarn kotlinx.serialization.Serializable
-dontwarn org.slf4j.impl.StaticLoggerBinder

# Dhizuku installer: talks to hidden framework binder interfaces through reflection and
# AIDL stubs whose runtime classes come from the boot classpath. Keep them intact so R8
# does not merge or strip the local IIntentSender implementation.
-keep class com.looker.droidify.installer.installers.dhizuku.** { *; }
-keep class android.content.IIntentSender { *; }
-keep class android.content.IIntentSender$* { *; }
-keep class android.content.IIntentReceiver { *; }
-keep class android.content.IIntentReceiver$* { *; }
-keep class com.rosan.dhizuku.api.** { *; }
-keep class com.rosan.dhizuku.shared.** { *; }
