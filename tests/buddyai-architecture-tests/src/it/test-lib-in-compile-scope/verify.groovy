def log = new File(basedir, "build.log").text
assert log.contains("org.assertj:assertj-core") : "expected the enforcer to report: org.assertj:assertj-core"
assert log.contains("Found Banned Dependency") || log.contains("banned") : "build failed, but not because of a banned dependency"
return true
