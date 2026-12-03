# Models use explicit JSON readers; no reflective serialization rules are needed.

# Native code finds these by name: the USB DAC engine (JNI exports named after the class) and ONNX Runtime (its JNI looks up classes, fields and constructors).
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keep class io.github.lnrdo.mytidal.playback.usb.UsbDac { *; }
-keep class ai.onnxruntime.** { *; }
