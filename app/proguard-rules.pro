# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# 保留行号与源文件名:release 开了 R8,不保留的话线上堆栈全是无行号
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 本工程没有反射/序列化的 keep 需求:持久化全部手写 org.json,枚举按自己的 key 字符串存取。
# 将来引入 Gson/Moshi/kotlinx.serialization 的反射路径,必须在这里补对应的 keep 规则。

# ONNX Runtime:libonnxruntime4j_jni.so 里的 JNI 代码用 FindClass/GetMethodID 按「类名字符串」
# 直接找 ai.onnxruntime.* (TensorInfo / OnnxValue / OnnxTensor / OrtSession$Result 等),
# R8 看不到这些引用,会把类改名或裁掉,运行时 JNI 拿到 null 类 → abort:
#   'JNI DETECTED ERROR IN APPLICATION: java_class == null in call to GetMethodID'
#   (convertToTensorInfo / convertOrtValueToONNXValue / Java_ai_onnxruntime_OrtSession_run)
# 所以整个包必须原样保留(类名、成员、方法签名都不能动)。
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile