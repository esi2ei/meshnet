PRAGMA foreign_keys = ON;
CREATE TABLE IF NOT EXISTS devices (
  device_id TEXT PRIMARY KEY,
  public_key_b64 TEXT NOT NULL,
  state TEXT NOT NULL CHECK(state IN ('ACTIVE','REVOKED')),
  created_at INTEGER NOT NULL,
  revoked_at INTEGER
);
CREATE TABLE IF NOT EXISTS enrollment_tokens (
  token_hash TEXT PRIMARY KEY,
  created_at BIGINT NOT NULL,
  expires_at BIGINT NOT NULL,
  used_at BIGINT,
  used_by_device_id TEXT REFERENCES devices(device_id)
);
CREATE INDEX IF NOT EXISTS idx_enrollment_tokens_expiry ON enrollment_tokens(expires_at, used_at);
CREATE TABLE IF NOT EXISTS request_nonces (
  device_id TEXT NOT NULL,
  nonce TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY(device_id, nonce),
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS mesh_groups (
  group_id TEXT PRIMARY KEY,
  owner_device_id TEXT NOT NULL,
  quorum_percent INTEGER NOT NULL DEFAULT 50 CHECK(quorum_percent BETWEEN 1 AND 100),
  gateway_enabled INTEGER NOT NULL DEFAULT 0,
  gateway_quota_bytes INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  FOREIGN KEY(owner_device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS group_members (
  group_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  role TEXT NOT NULL CHECK(role IN ('owner','manager','arbitrator','member')),
  state TEXT NOT NULL CHECK(state IN ('ACTIVE','REVOKED')),
  joined_at INTEGER NOT NULL,
  joined_after_seq INTEGER NOT NULL DEFAULT 0,
  revoked_at INTEGER,
  PRIMARY KEY(group_id, device_id),
  FOREIGN KEY(group_id) REFERENCES mesh_groups(group_id),
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS group_manager_records (
  group_id TEXT NOT NULL,
  manager_device_id TEXT NOT NULL,
  generation INTEGER NOT NULL DEFAULT 0 CHECK(generation >= 0),
  state TEXT NOT NULL CHECK(state IN ('ACTIVE','SUSPENDED','REPLACED','REVOKED')),
  suspended_at INTEGER,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY(group_id, manager_device_id),
  FOREIGN KEY(group_id) REFERENCES mesh_groups(group_id),
  FOREIGN KEY(manager_device_id) REFERENCES devices(device_id)
);
CREATE INDEX IF NOT EXISTS idx_group_manager_state ON group_manager_records(group_id, state, manager_device_id);
CREATE TABLE IF NOT EXISTS signed_prekeys (
  device_id TEXT PRIMARY KEY,
  key_id INTEGER NOT NULL,
  public_key_b64 TEXT NOT NULL,
  signature_b64 TEXT NOT NULL,
  ed25519_public_key_b64 TEXT,
  published_at INTEGER NOT NULL,
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS one_time_prekeys (
  device_id TEXT NOT NULL,
  key_id INTEGER NOT NULL,
  public_key_b64 TEXT NOT NULL,
  signature_b64 TEXT,
  published_at INTEGER NOT NULL,
  consumed_at INTEGER,
  PRIMARY KEY(device_id, key_id),
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS messages (
  group_id TEXT NOT NULL,
  message_id TEXT NOT NULL,
  author_device_id TEXT NOT NULL,
  ciphertext_b64 TEXT NOT NULL,
  revision INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  expires_at INTEGER,
  deleted_at INTEGER,
  PRIMARY KEY(group_id, message_id),
  FOREIGN KEY(group_id) REFERENCES mesh_groups(group_id),
  FOREIGN KEY(author_device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS message_events (
  seq INTEGER PRIMARY KEY AUTOINCREMENT,
  group_id TEXT NOT NULL,
  message_id TEXT NOT NULL,
  event_type TEXT NOT NULL CHECK(event_type IN ('CREATE','EDIT','DELETE','EXPIRE')),
  actor_device_id TEXT NOT NULL,
  revision INTEGER NOT NULL,
  ciphertext_b64 TEXT,
  request_signature_b64 TEXT,
  created_at INTEGER NOT NULL,
  FOREIGN KEY(group_id, message_id) REFERENCES messages(group_id, message_id)
);
CREATE INDEX IF NOT EXISTS idx_message_events_group_seq ON message_events(group_id, seq);
CREATE TABLE IF NOT EXISTS proposals (
  proposal_id TEXT PRIMARY KEY,
  group_id TEXT NOT NULL,
  kind TEXT NOT NULL CHECK(kind IN ('GOVERNANCE','ARBITRATION')),
  author_device_id TEXT NOT NULL,
  title TEXT NOT NULL,
  payload_hash TEXT NOT NULL,
  eligible_json TEXT NOT NULL,
  quorum_percent INTEGER NOT NULL,
  ends_at INTEGER NOT NULL,
  status TEXT NOT NULL CHECK(status IN ('OPEN','APPROVED','REJECTED','NO_QUORUM')),
  yes_count INTEGER NOT NULL DEFAULT 0,
  no_count INTEGER NOT NULL DEFAULT 0,
  abstain_count INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  decided_at INTEGER,
  FOREIGN KEY(group_id) REFERENCES mesh_groups(group_id),
  FOREIGN KEY(author_device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS votes (
  proposal_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  choice TEXT NOT NULL CHECK(choice IN ('YES','NO','ABSTAIN')),
  signature_b64 TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY(proposal_id, device_id),
  FOREIGN KEY(proposal_id) REFERENCES proposals(proposal_id),
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS gateway_usage_events (
  event_id TEXT PRIMARY KEY,
  session_id TEXT NOT NULL,
  group_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  bytes_up INTEGER NOT NULL CHECK(bytes_up >= 0),
  bytes_down INTEGER NOT NULL CHECK(bytes_down >= 0),
  sequence INTEGER NOT NULL,
  signature_b64 TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  UNIQUE(session_id, sequence),
  FOREIGN KEY(group_id) REFERENCES mesh_groups(group_id),
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS gateway_sessions (
  session_id TEXT PRIMARY KEY, group_id TEXT NOT NULL, device_id TEXT NOT NULL,
  max_bytes INTEGER NOT NULL CHECK(max_bytes > 0), bytes_up INTEGER NOT NULL DEFAULT 0,
  bytes_down INTEGER NOT NULL DEFAULT 0, last_sequence INTEGER NOT NULL DEFAULT 0,
  state TEXT NOT NULL CHECK(state IN ('ACTIVE','IN_USE','FINISHED','EXPIRED')),
  expires_at INTEGER NOT NULL, created_at INTEGER NOT NULL,
  FOREIGN KEY(group_id) REFERENCES mesh_groups(group_id),
  FOREIGN KEY(device_id) REFERENCES devices(device_id)
);
CREATE TABLE IF NOT EXISTS settlement_events (
  tx_signature TEXT PRIMARY KEY,
  order_pda TEXT NOT NULL UNIQUE,
  program_id TEXT NOT NULL,
  status TEXT NOT NULL CHECK(status IN ('RELEASED','REFUNDED')),
  amount_base_units BIGINT NOT NULL CHECK(amount_base_units > 0),
  slot BIGINT NOT NULL,
  block_time BIGINT,
  mint TEXT NOT NULL,
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS audit_events (
  seq INTEGER PRIMARY KEY AUTOINCREMENT,
  group_id TEXT NOT NULL,
  actor_device_id TEXT NOT NULL,
  action TEXT NOT NULL,
  object_id TEXT NOT NULL,
  request_signature_b64 TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_gateway_sessions_group_day ON gateway_sessions(group_id, created_at, state);
CREATE INDEX IF NOT EXISTS idx_gateway_usage_session_seq ON gateway_usage_events(session_id, sequence);
CREATE INDEX IF NOT EXISTS idx_group_members_device_state ON group_members(device_id, state);


CREATE TABLE IF NOT EXISTS device_identity_roots (
  device_id TEXT PRIMARY KEY REFERENCES devices(device_id),
  root_device_id TEXT NOT NULL REFERENCES devices(device_id),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_device_identity_roots_root ON device_identity_roots(root_device_id,device_id);

CREATE TABLE IF NOT EXISTS owner_device_approvals (
  owner_device_id TEXT NOT NULL REFERENCES devices(device_id),
  linked_device_id TEXT NOT NULL REFERENCES devices(device_id),
  key_fingerprint TEXT NOT NULL,
  generation INTEGER NOT NULL CHECK(generation > 0),
  state TEXT NOT NULL CHECK(state IN ('ACTIVE','REVOKED')),
  source TEXT NOT NULL CHECK(source IN ('OWNER_SIGNATURE','RECOVERY_CODE')),
  approval_signature_b64 TEXT,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY(owner_device_id, linked_device_id),
  CHECK(owner_device_id <> linked_device_id)
);
CREATE INDEX IF NOT EXISTS idx_owner_device_approvals_owner_state ON owner_device_approvals(owner_device_id,state,linked_device_id);

CREATE TABLE IF NOT EXISTS device_recovery_grants (
  recovery_id TEXT PRIMARY KEY,
  owner_device_id TEXT NOT NULL REFERENCES devices(device_id),
  salt_b64 TEXT NOT NULL,
  derived_hash_b64 TEXT NOT NULL,
  iterations INTEGER NOT NULL CHECK(iterations BETWEEN 210000 AND 2000000),
  expires_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  used_at INTEGER,
  used_by_device_id TEXT REFERENCES devices(device_id)
);
CREATE INDEX IF NOT EXISTS idx_device_recovery_owner_expiry ON device_recovery_grants(owner_device_id,expires_at,used_at);

CREATE TABLE IF NOT EXISTS device_revocation_events (
  event_id TEXT PRIMARY KEY,
  owner_device_id TEXT NOT NULL REFERENCES devices(device_id),
  target_device_id TEXT NOT NULL REFERENCES devices(device_id),
  key_fingerprint TEXT NOT NULL,
  generation INTEGER NOT NULL CHECK(generation > 0),
  created_at INTEGER NOT NULL,
  signature_b64 TEXT NOT NULL,
  required_recipients_json TEXT NOT NULL,
  UNIQUE(target_device_id,generation)
);
CREATE TABLE IF NOT EXISTS device_revocation_deliveries (
  event_id TEXT NOT NULL REFERENCES device_revocation_events(event_id),
  recipient_device_id TEXT NOT NULL REFERENCES devices(device_id),
  acknowledged_at INTEGER,
  PRIMARY KEY(event_id,recipient_device_id)
);

CREATE TABLE IF NOT EXISTS relay_offers (
  offer_id TEXT PRIMARY KEY,
  group_id TEXT NOT NULL REFERENCES mesh_groups(group_id),
  provider_device_id TEXT NOT NULL REFERENCES devices(device_id),
  max_bytes BIGINT NOT NULL CHECK(max_bytes > 0),
  expires_at BIGINT NOT NULL,
  legal_policy_version TEXT NOT NULL,
  consent_receipt_id TEXT NOT NULL UNIQUE,
  consented_at BIGINT NOT NULL,
  consent_signature_b64 TEXT NOT NULL,
  state TEXT NOT NULL CHECK(state IN ('ACTIVE','WITHDRAWN','EXPIRED')),
  withdrawn_at BIGINT,
  withdrawal_signature_b64 TEXT,
  created_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_relay_offers_group_state_expiry ON relay_offers(group_id,state,expires_at);
CREATE TABLE IF NOT EXISTS gateway_capacity_leases (
  group_id TEXT NOT NULL REFERENCES mesh_groups(group_id),
  gateway_device_id TEXT NOT NULL REFERENCES devices(device_id),
  quota_bytes BIGINT NOT NULL CHECK(quota_bytes > 0),
  assigned_bytes BIGINT NOT NULL CHECK(assigned_bytes >= 0 AND assigned_bytes <= quota_bytes),
  issued_at BIGINT NOT NULL,
  expires_at BIGINT NOT NULL,
  signature_b64 TEXT NOT NULL,
  PRIMARY KEY(group_id,gateway_device_id)
);
CREATE INDEX IF NOT EXISTS idx_gateway_capacity_group_expiry ON gateway_capacity_leases(group_id,expires_at);
CREATE TABLE IF NOT EXISTS relay_allocations (
  allocation_id TEXT PRIMARY KEY,
  group_id TEXT NOT NULL REFERENCES mesh_groups(group_id),
  transfer_id TEXT NOT NULL,
  gateway_device_id TEXT NOT NULL REFERENCES devices(device_id),
  assigned_bytes BIGINT NOT NULL CHECK(assigned_bytes > 0),
  expires_at BIGINT NOT NULL,
  created_at BIGINT NOT NULL,
  UNIQUE(group_id,transfer_id,gateway_device_id)
);

CREATE TABLE IF NOT EXISTS settlement_agreements (
  order_id TEXT NOT NULL,
  group_id TEXT NOT NULL REFERENCES mesh_groups(group_id),
  buyer_device_id TEXT NOT NULL REFERENCES devices(device_id),
  provider_device_id TEXT NOT NULL REFERENCES devices(device_id),
  amount_base_units BIGINT NOT NULL CHECK(amount_base_units > 0),
  evidence_hash TEXT NOT NULL,
  buyer_signature_b64 TEXT,
  buyer_created_at BIGINT,
  provider_signature_b64 TEXT,
  provider_created_at BIGINT,
  state TEXT NOT NULL CHECK(state IN ('AWAITING_COUNTERPARTY','BILATERALLY_CONSENTED','FINALIZED','REVERSED')),
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  PRIMARY KEY(group_id,order_id),
  CHECK(buyer_device_id <> provider_device_id)
);
CREATE TABLE IF NOT EXISTS receiver_usage_attestations (
  session_id TEXT NOT NULL REFERENCES gateway_sessions(session_id),
  transfer_id TEXT NOT NULL,
  receiver_device_id TEXT NOT NULL REFERENCES devices(device_id),
  bytes_accepted BIGINT NOT NULL CHECK(bytes_accepted >= 0),
  bytes_delivered BIGINT NOT NULL CHECK(bytes_delivered >= 0 AND bytes_delivered <= bytes_accepted),
  signature_b64 TEXT NOT NULL,
  created_at BIGINT NOT NULL,
  PRIMARY KEY(session_id,transfer_id)
);
CREATE TABLE IF NOT EXISTS wallet_ledger_entries (
  entry_id TEXT PRIMARY KEY,
  owner_device_id TEXT NOT NULL REFERENCES devices(device_id),
  order_id TEXT NOT NULL,
  side TEXT NOT NULL CHECK(side IN ('DEBIT','CREDIT')),
  amount_base_units BIGINT NOT NULL CHECK(amount_base_units > 0),
  state TEXT NOT NULL CHECK(state IN ('PENDING','CONFIRMED','REVERSED')),
  sequence BIGINT NOT NULL CHECK(sequence > 0),
  chain_signature TEXT,
  confirmed_at BIGINT,
  created_at BIGINT NOT NULL,
  UNIQUE(owner_device_id,order_id,side)
);

CREATE TABLE IF NOT EXISTS dispute_cases (
  case_id TEXT PRIMARY KEY,
  group_id TEXT NOT NULL REFERENCES mesh_groups(group_id),
  proposal_id TEXT NOT NULL UNIQUE REFERENCES proposals(proposal_id),
  case_parties_json TEXT NOT NULL,
  appeal_deadline BIGINT NOT NULL,
  current_round INTEGER NOT NULL DEFAULT 1 CHECK(current_round > 0),
  generation INTEGER NOT NULL DEFAULT 1 CHECK(generation > 0),
  state TEXT NOT NULL CHECK(state IN ('OPEN','DECIDED','APPEALED','CLOSED')),
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS dispute_evidence (
  evidence_id TEXT PRIMARY KEY,
  case_id TEXT NOT NULL REFERENCES dispute_cases(case_id),
  uploader_device_id TEXT NOT NULL REFERENCES devices(device_id),
  digest TEXT NOT NULL,
  ciphertext_b64 TEXT NOT NULL,
  visible_to_json TEXT NOT NULL,
  size_bytes INTEGER NOT NULL CHECK(size_bytes > 0),
  created_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_dispute_evidence_case_created ON dispute_evidence(case_id,created_at);
CREATE TABLE IF NOT EXISTS dispute_appeals (
  appeal_id TEXT PRIMARY KEY,
  case_id TEXT NOT NULL REFERENCES dispute_cases(case_id),
  evidence_id TEXT NOT NULL REFERENCES dispute_evidence(evidence_id),
  party_device_id TEXT NOT NULL REFERENCES devices(device_id),
  digest TEXT NOT NULL,
  signature_b64 TEXT NOT NULL,
  created_at BIGINT NOT NULL,
  UNIQUE(case_id,evidence_id,party_device_id)
);
CREATE TABLE IF NOT EXISTS arbitration_rounds (
  case_id TEXT NOT NULL REFERENCES dispute_cases(case_id),
  round INTEGER NOT NULL CHECK(round > 0),
  proposal_id TEXT NOT NULL UNIQUE REFERENCES proposals(proposal_id),
  panel_json TEXT NOT NULL,
  quorum INTEGER NOT NULL CHECK(quorum > 0),
  deadline BIGINT NOT NULL,
  state TEXT NOT NULL CHECK(state IN ('OPEN','QUORUM_MET_YES','QUORUM_MET_NO','TIED','TIMED_OUT','INVALID')),
  generation INTEGER NOT NULL CHECK(generation > 0),
  replaced_by_round INTEGER,
  created_at BIGINT NOT NULL,
  PRIMARY KEY(case_id,round)
);
