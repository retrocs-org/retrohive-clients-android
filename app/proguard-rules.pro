# Release shrinking rules.
#
# Empty of rules, and present on purpose: app/build.gradle.kts names this file,
# and a named file that is not there fails the release build. Debug never reads
# it, which is why nothing noticed.
#
# Nothing to add yet. The two libraries that usually need keeping are handled
# already: kotlinx.serialization ships its own rules through the plugin, and
# Room generates plain classes with no reflection. If a release build ever throws
# SerializationException or ClassNotFoundException on a model, this is where the
# keep rule goes - and the rule to reach for first is:
#
#   -keep,includedescriptorclasses class org.retrocs.retrohive.data.**$$serializer { *; }
#   -keepclassmembers class org.retrocs.retrohive.data.** { *** Companion; }
#
# Left commented rather than applied, because a keep rule nobody needs is dead
# weight that silently stops the shrinker doing its job.
