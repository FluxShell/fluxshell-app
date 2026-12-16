# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in android-sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

-dontobfuscate
#-renamesourcefileattribute SourceFile
#-keepattributes SourceFile,LineNumberTable

# Preserve dynamically loaded SSH implementations
-keep class com.jcraft.jsch.jce.** { *; }
-keep class com.jcraft.jsch.bc.** { *; }
-keep class com.jcraft.jsch.jbcrypt.** { *; }
-keep class com.jcraft.jsch.juz.** { *; }
-keep class com.jcraft.jsch.jcraft.** { *; }
-keep class com.jcraft.jsch.DH* { *; }
-keep class com.jcraft.jsch.CipherNone { *; }
-keep class com.jcraft.jsch.UserAuthNone { *; }
-keep class com.jcraft.jsch.UserAuthPassword { *; }
-keep class com.jcraft.jsch.UserAuthPublicKey { *; }
-keep class com.jcraft.jsch.UserAuthKeyboardInteractive { *; }

# Preserve AndroidX future runtime contracts
-keep interface com.google.common.util.concurrent.ListenableFuture { *; }
-keep class androidx.concurrent.futures.ResolvableFuture { *; }
-keep class androidx.concurrent.futures.AbstractResolvableFuture* { *; }

-keep class com.termux.shared.file.FluxNativeDelete { *; }

-keep class com.termux.app.FluxSftpPublish { *; }
