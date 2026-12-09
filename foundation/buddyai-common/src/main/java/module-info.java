/** Canonical JSON (RFC 8785), SHA-256, ULIDs and Result. No dependency on other BuddyAI modules. */
module in.buddyai.assistant.common {
  requires transitive tools.jackson.databind;
  requires transitive com.fasterxml.jackson.annotation;
  requires static org.jspecify;

  exports in.buddyai.assistant.common.json;
  exports in.buddyai.assistant.common.hash;
  exports in.buddyai.assistant.common.id;
  exports in.buddyai.assistant.common.result;

  opens in.buddyai.assistant.common.json to tools.jackson.databind;
  opens in.buddyai.assistant.common.hash to tools.jackson.databind;
  opens in.buddyai.assistant.common.id to tools.jackson.databind;
}
