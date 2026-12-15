# Preserve package-private superclass access in Kotlin's collection multifile classes.
# Work around R8's packageScope repackaging issue without disabling other optimizations.
-keeppackagenames kotlin.collections
