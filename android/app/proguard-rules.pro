# kotlinx.serialization keeps its generated serializers through its own rules.
-keepattributes *Annotation*, InnerClasses

# Glance creates widget actions by reflection (class name + no-arg
# constructor): without this, R8 drops the constructor and the widget's
# checkbox does nothing in release builds.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
