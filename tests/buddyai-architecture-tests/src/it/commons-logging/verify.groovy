def log = new File(basedir, "build.log").text
assert log.contains("commons-logging:commons-logging") : "expected the enforcer to report: commons-logging:commons-logging"
assert log.contains("Found Banned Dependency") || log.contains("banned") : "build failed, but not because of a banned dependency"
return true
