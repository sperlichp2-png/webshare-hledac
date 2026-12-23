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
