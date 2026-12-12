# Keep the names of our own classes: stack traces and the exported-component check stay readable.
-keepnames class io.github.namanwtf.engram.**
-keep class net.zetetic.database.** { *; }
-keep class io.github.namanwtf.cosmos.** { *; }
# ONNX Runtime's Java API is called from its native library by name (tensors, results, exceptions)
-keep class ai.onnxruntime.** { *; }
