def log = new File(basedir, "build.log").text
assert log.contains("(enforce-core-storage-users) on project") : "build failed, but not in the enforce-core-storage-users execution"
assert log.contains("in.buddyai:buddyai-core-storage:jar") && log.contains("banned via the exclude/include list") :
    "expected the enforcer to report in.buddyai:buddyai-core-storage as banned"
return true
