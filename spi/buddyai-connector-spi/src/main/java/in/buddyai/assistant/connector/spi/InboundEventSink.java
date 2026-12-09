package in.buddyai.assistant.connector.spi;

import in.buddyai.assistant.contracts.event.Event;

/**
 * Receives events a connector observes. Only MessageReceived and CallEvent (UNTRUSTED_EXTERNAL) or HaStateChanged /
 * FrigateDetection (VERIFIED_SYSTEM, home connectors only). The SDK stamps provenance; connectors cannot set trust.
 */
public interface InboundEventSink {

  void emit(Event event);
}
