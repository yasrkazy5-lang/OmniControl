# CI verification target

This branch contains the current Android source state after adding live relay status reporting and the final accessibility label-matching cleanup.

The required check is the `Android CI` workflow:
- JDK 17
- Gradle 8.9
- `:app:assembleDebug`
- upload `app-debug.apk`

This documentation file exists only to trigger a pull-request CI run against the current source tree. It does not change application behavior.
