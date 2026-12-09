package in.buddyai.assistant.tests.arch.fixtures.r5.good.core.app.config;

/** Architecture-rule fixture; never used at runtime. */
public final class EnvConfig {
  String a() { return System.getenv("BUDDYAI_X"); }
}

