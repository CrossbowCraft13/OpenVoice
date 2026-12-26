# Native code looks these up by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class io.github.crossbowcraft13.openvoice.llm.LlamaEngine { *; }
-keep class io.github.crossbowcraft13.openvoice.llm.LlamaEngine$Companion { *; }
-keep class io.github.crossbowcraft13.openvoice.llm.Utf8Assembler { *; }

# Shizuku starts this one by name, in another process.
-keep class io.github.crossbowcraft13.openvoice.screen.HiddenDisplayService { *; }

# The source is public, so readable crash reports are worth more than short names.
-dontobfuscate
