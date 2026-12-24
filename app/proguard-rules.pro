# Appka se jen zmenšuje a optimalizuje, názvy zůstávají (čitelné chyby, žádná překvapení s reflexí).
-dontobfuscate
-keep class cz.sperlich.webshare.** { *; }
# Dekodér zvuku AC3/DTS se načítá podle jména a volá ho nativní knihovna.
-keep class androidx.media3.decoder.** { *; }
-keep class * implements com.google.android.gms.cast.framework.OptionsProvider { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# SFTP: šifry a další části knihovny JSch se načítají podle jména.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.sun.jna.**
-dontwarn org.ietf.jgss.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.slf4j.**
-dontwarn org.apache.logging.log4j.**
