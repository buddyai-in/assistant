def log = new File(basedir, "build.log").text
assert log.contains("io.modelcontextprotocol.sdk:mcp") : "expected the enforcer to report: io.modelcontextprotocol.sdk:mcp"
assert log.contains("Found Banned Dependency") || log.contains("banned") : "build failed, but not because of a banned dependency"
return true
