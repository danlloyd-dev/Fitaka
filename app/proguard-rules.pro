# Project-specific R8 rules. Room and Compose ship their own consumer rules.

# LiteRT-LM (the assistant's model runner) ships no consumer rules (its 0.20.0 .aar has no proguard.txt).
# Its native code calls back into its Kotlin classes by name (message and inference callbacks) and it
# reads tool descriptions with gson, so R8 must neither rename nor remove them.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**
