# Keep the names of our own classes: tools/ci/manifest_check.py reads the finished APK's dex to prove which packages touch what.
-keepnames class io.github.namanwtf.engram.**
-keep class net.zetetic.database.** { *; }
-keep class io.github.namanwtf.cosmos.** { *; }
