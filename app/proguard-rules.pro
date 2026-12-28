-keep class com.smartshop.ranker.memory.** { *; }
-keepclasseswithmembernames class com.smartshop.ranker.llm.LlamaBridge {
    native <methods>;
}
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
