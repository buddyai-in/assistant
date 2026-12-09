def log = new File(basedir, "build.log").text
assert log.contains("mysql-connector-java") : "expected the license check to name mysql-connector-java"
assert log.contains("blacklisted") || log.contains("GPL") : "build failed, but not because of a GPL license"
return true
