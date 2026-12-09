# Nextcloud android-library: slf4j 1.x looks up an optional binding at runtime.
-dontwarn org.slf4j.impl.StaticLoggerBinder
# OCS responses are parsed with Gson into the library's model classes.
-keep class com.owncloud.android.lib.** { *; }
-keep class com.nextcloud.** { *; }
