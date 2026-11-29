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
