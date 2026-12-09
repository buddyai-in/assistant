def log = new File(basedir, "build.log").text
// The blacklist line "Excluded licenses (blacklist): [GPL, AGPL]" is always printed, so assert on the failure itself.
assert log.contains("There are some forbidden licenses used") : "build failed, but not because of the license blacklist"
assert log.contains("License: 'GPL' used by 1 dependencies") : "expected the GPL license to be reported"
assert log.contains("mysql-connector-java") : "expected the license check to name mysql-connector-java"
return true
