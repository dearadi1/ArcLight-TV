# AndroidX and Media3 supply their own consumer rules.
# Ktor's optional IntelliJ debugger probe already handles the missing JVM management API.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
