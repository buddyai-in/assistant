package in.buddyai.assistant.tests.arch.fixtures.r5.bad.connector.voice;

/** Architecture-rule fixture; never used at runtime. */
public final class EnvReader {
  String a() { return System.getenv("TOKEN"); }
  Object b() { return System.getenv(); }
}

