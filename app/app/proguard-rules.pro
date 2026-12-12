# Keep Android manifest components & standard Material/AppCompat classes
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.haos.ctl.BootReceiver { *; }
-keep class com.haos.ctl.TermuxResultReceiver { *; }
-keep class com.haos.ctl.HaosService { *; }
-keep class com.haos.ctl.HaosApp { *; }
-keep class com.haos.ctl.*Activity { *; }
-keep class com.haos.ctl.*Fragment { *; }
