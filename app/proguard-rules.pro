# The app uses no reflection, no serialisation library and no dynamic class
# loading, so R8's defaults are almost enough on their own. These keeps are
# belt-and-braces for the pieces the framework instantiates by name from the
# manifest — if R8 ever renamed one, the failure would be an app that installs
# and then does nothing.
-keep class com.parchipos.app.MainActivity { *; }
-keep class com.parchipos.app.menu.MenuActivity { *; }
-keep class com.parchipos.app.sales.SalesActivity { *; }
-keep class com.parchipos.app.settings.SettingsActivity { *; }
-keep class com.parchipos.app.customers.LedgerActivity { *; }
-keep class com.parchipos.app.sync.CloudActivity { *; }
-keep class com.parchipos.app.ParchiApp { *; }
-keep class com.parchipos.app.SyncJob { *; }

# Line numbers make a crash report from a shop phone worth reading.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
