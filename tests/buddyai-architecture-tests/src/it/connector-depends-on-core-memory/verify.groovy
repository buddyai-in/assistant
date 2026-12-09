def log = new File(basedir, "build.log").text
assert log.contains("in.buddyai:buddyai-core-memory") : "expected the enforcer to report: in.buddyai:buddyai-core-memory"
assert log.contains("Found Banned Dependency") || log.contains("banned") : "build failed, but not because of a banned dependency"
return true
