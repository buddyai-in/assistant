def log = new File(basedir, "build.log").text
assert log.contains("org.springframework:spring-context") : "expected the enforcer to report: org.springframework:spring-context"
assert log.contains("Found Banned Dependency") || log.contains("banned") : "build failed, but not because of a banned dependency"
return true
