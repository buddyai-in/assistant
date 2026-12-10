package in.buddyai.assistant.core.audit.api;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;

public record AuditReceipt(long seq, Ulid eventId, Sha256Digest hash) {}
