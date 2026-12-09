def log = new File(basedir, "build.log").text
assert log.contains("org.whispersystems:signal-service-java") : "expected the enforcer to report: org.whispersystems:signal-service-java"
assert log.contains("Found Banned Dependency") || log.contains("banned") : "build failed, but not because of a banned dependency"
return true
