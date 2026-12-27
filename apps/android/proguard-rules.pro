# R8 shrinks and optimises the release code. It does not rename: the source is public, so a new name hides nothing, and
# the class names in the log and in a crash of a tester stay readable. A rule is added here only when a run proves it.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
