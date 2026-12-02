# Gson 按字段名反射读写配置；混淆字段名会静默丢存档（读出来是默认值，不报错）。
-keep class com.rocoplayer.rocoeq.core.EqConfig { *; }
-keep class com.rocoplayer.rocoeq.core.EqConfig$ParamBand { *; }
-keep class com.rocoplayer.rocoeq.core.EqConfig$Effects { *; }
-keepattributes Signature
-keepattributes *Annotation*
