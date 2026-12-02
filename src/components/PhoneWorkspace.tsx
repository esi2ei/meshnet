import React, { useEffect, useRef, useState } from 'react';
import { Activity, Bluetooth, ChevronRight, FileUp, FileDown, Home, Mic, MicOff, MoreHorizontal, Network, Power, Radio, Settings2, ShieldCheck, Wifi, Wallet, Users, MessageCircle, FolderOpen } from 'lucide-react';

type GroupCapabilityStatus = {
  active: boolean;
  optedIn?: boolean;
  dataTransfersEnabled: boolean;
  reason?: string;
  activeMemberCount: number;
  v7ReadyCount: number;
  v6OnlyCount: number;
  expiredCount: number;
  unknownCount: number;
  members: Array<{ memberId: string; state: 'UNKNOWN' | 'V6_ONLY' | 'V7_READY' | 'EXPIRED' | 'KEY_CHANGED'; issuedAt: number | null; expiresAt: number | null }>;
};

type GroupDeliveryProgress = {
  messageId: string;
  state: 'QUEUED' | 'SENDING' | 'PARTIAL' | 'DELIVERED_TO_SNAPSHOT' | 'EXPIRED' | 'CANCELLED' | 'FAILED';
  label: string;
  createdAt: number;
  expiresAt: number;
  attempts: number;
  totalRecipients: number;
  acceptedRecipients: number;
  deliveredRecipients: number;
  readRecipients: number;
  members: Array<{ memberId: string; receipt: 'ACCEPTED' | 'DELIVERED' | 'READ' | null; updatedAt: number | null }>;
};

type GroupDeliveryProgressStatus = {
  available: boolean;
  reason: string | null;
  rows: GroupDeliveryProgress[];
};

type E2eeStatus = {
  configured: boolean;
  controlPlaneUrl?: string;
  enabled: boolean;
  groupId?: string | null;
  state: string;
  detail: string;
  nativeProvider?: string;
};
type E2eeInboxItem = {
  sequence: number;
  type: string;
  senderDeviceId?: string;
  messageId?: string;
  plaintext?: string;
  sessionId?: string;
};
type GroupManagerRegistry = {
  groupId?: string;
  ownerDeviceId?: string;
  reason?: string;
  isOwner: boolean;
  managers: Array<{ managerDeviceId: string; generation: number; state: 'ACTIVE' | 'SUSPENDED' | 'REPLACED' | 'REVOKED'; membershipState?: string; suspendedAt?: number | null; updatedAt: number }>;
};
type AuthoritativeGroupMemberRegistry = {
  available: boolean;
  groupId?: string;
  ownerDeviceId?: string;
  isOwner: boolean;
  reason?: string;
  members: Array<{ deviceId: string; role: 'owner' | 'manager' | 'arbitrator' | 'member'; joinedAt: number; joinedAfterSeq: number }>;
};

type GlobalBridgeStatus = {
  optedIn: boolean;
  enabled: boolean;
  ready: boolean;
  pendingCount: number;
  detail: string;
};

type NativeRuntimeStatus = {
  native: boolean;
  running: boolean;
  localNodeId: string | null;
  onlineIntegrationsEnabled: boolean;
  walletBusy: boolean;
  walletAddress: string | null;
  offlineWalletAddress: string | null;
  offlineWalletTransfers: Array<{ id: string; recipient: string; amountMinor: number; createdAt: number; status: string }>;
  offlineWalletReceipts: Array<{ id: string; sender: string; amountMinor: number; createdAt: number; asset: string }>;
  offlineWalletBudget: { enabled: boolean; dailyCap: number; spentToday: number; remaining: number; alertPercent: number; alertDue: boolean; day: string; clockRollbackDetected: boolean };
  offlineLibrary: Array<{ id: string; name: string; size: number; createdAt: number; local: boolean; origin: string | null; pending: boolean; visibility?: 'PUBLIC' | 'PRIVATE'; ownerId?: string | null }>;
  privateFileRecipients: Array<{ nodeId: string; label: string }>;
  offlineNetworkRunning: boolean;
  offlineNodeIp: string | null;
  offlinePortalUrl: string | null;
  groupCapabilityStatus: GroupCapabilityStatus;
  groupDeliveryProgressStatus: GroupDeliveryProgressStatus;
  groupPolicyJournalStatus: { available: boolean; reason: string | null; rows: Array<{ commandId: string; kind: string; actorId: string; targetId: string; payload: string; createdAt: number }> };
  groupPolicyTally: { available: boolean; reason: string | null; proposals: Array<{ proposalId: string; proposal: string; yes: number; no: number; abstain: number; eligible: number; rosterComplete: boolean; localQuorumPassed: boolean }> };
  internetGatewayStatus: {
    available: boolean; reason?: string | null; groupId?: string; enabled?: boolean;
    dailyQuotaBytes?: number; committedBytes?: number; reservedBytes?: number;
    revokedUnclaimedSessions?: number; inUseSessionsDrain?: boolean;
    proxy?: string; token?: string; expiresAt?: number;
    maxBytes?: number; protocol?: string; credentialsExpired?: boolean;
    busy?: boolean; operation?: string;
  };
  settlementLookup: {
    available: boolean; reason?: string | null; orderPda?: string; queriedAt?: number;
    busy?: boolean; operation?: string;
    record?: { tx_signature?: string; order_pda?: string; program_id?: string; status?: string;
      amount_base_units?: string | number; slot?: number; block_time?: number | null; mint?: string; created_at?: number };
  };
  authoritativeGovernance: {
    available: boolean; reason?: string | null; groupId?: string; updatedAt?: number;
    busy?: boolean; operation?: string;
    proposals: Array<{
      proposal_id?: string; proposalId?: string; kind?: string; title?: string;
      payload_hash?: string; status?: string; ends_at?: number; quorum_percent?: number;
      yes_count?: number; no_count?: number; abstain_count?: number; eligible_json?: string;
      decided_at?: number | null; my_vote?: string | null;
    }>;
  };
  groupPolicyFeatures: {
    available: boolean; reason: string | null; verifiedJournalEntries?: number; activeMemberCount?: number;
    rosterComplete?: boolean; locallyTenureEligibleCount?: number; reportCount?: number; endorsementCount?: number;
    reputationSignalCount?: number;
    bindingGovernanceEnabled?: boolean; ownerDeviceRegistryEnabled?: boolean;
    moderatorAuthorityEnabled?: boolean; arbitrationAuthorityEnabled?: boolean; authorityNote?: string;
    reports?: Array<{ reportId: string; reporterId: string; subjectId: string; evidenceDigest: string; appealCount: number; privateEvidence: boolean; state: string }>;
    endorsements?: Array<{ subjectId: string; endorserId: string; evidenceDigest: string; createdAt: number }>;
    reputationSignals?: Array<{ subjectId: string; sourceId: string; weight: number; evidenceDigest: string; evidenceVerified: boolean; createdAt: number }>;
    reputationScores?: Array<{ subjectId: string; score: number; independentlyVerifiedSignalCount: number }>;
    arbitrationTallies?: Array<{ caseId: string; yes: number; no: number; abstain: number; voters: number; bindingDecision: boolean | null }>;
  };
  overlayTrafficStatus: {
    available: boolean; reason: string | null; billable: false; scope?: string; accountingType?: string;
    recentBytesUp?: number; recentBytesDown?: number; displayedRows?: number; snapshotLimit?: number;
    rows: Array<{ peerId: string; sessionId: string; bytesUp: number; bytesDown: number; totalBytes: number; sequence: number; updatedAt: number }>;
  };
  e2eeStatus: E2eeStatus;
  e2eeInbox: E2eeInboxItem[];
  e2eeOwnedMessages: Array<{ messageId: string; revision: number; createdAt: number; updatedAt: number; expiresAt?: number; deleted: boolean }>;
  globalBridgeStatus: GlobalBridgeStatus;
  platform: string;
  recentEvents: string[];
};

type NativeBridge = {
  getRuntimeStatus: () => string;
  startMesh: (passphrase: string) => void;
  stopMesh: () => void;
  sendMessage: (message: string) => boolean;
  sendE2eeGroupMessage: (message: string, expiresInSeconds: number) => string;
  listGroupManagerRecords: () => string;
  transitionGroupManager: (targetManagerId: string, expectedGeneration: number, action: string, replacementManagerId: string | null) => string;
  listAuthoritativeGroupMembers: () => string;
  addAuthoritativeGroupMember: (deviceId: string, role: string) => string;
  revokeAuthoritativeGroupMember: (deviceId: string) => string;
  mutateE2eeGroupMessage: (messageId: string, kind: string, replacementText: string | null) => boolean;
  cancelGroupDeliveryMessage: (messageId: string) => boolean;
  setExperimentalGroupDeliveryEnabled: (enabled: boolean) => boolean;
  configureE2eeControlPlane: (baseUrl: string) => boolean;
  refreshAuthoritativeProposals: () => boolean;
  createAuthoritativeProposal: (title: string, durationHours: number) => boolean;
  createAuthoritativeArbitrationProposal: (title: string, durationHours: number, casePartyIds: string) => boolean;
  castAuthoritativeVote: (proposalId: string, choice: string) => boolean;
  configureInternetGateway: (enabled: boolean, dailyQuotaBytes: number) => boolean;
  requestInternetGatewayCredentials: () => boolean;
  lookupFinalizedSettlement: (orderPda: string) => boolean;
  setGroupE2eeEnabled: (enabled: boolean) => boolean;
  setGlobalBridgeEnabled: (enabled: boolean) => boolean;
  acknowledgeE2eeInboxEvent: (sequence: number) => boolean;
  publishGroupPolicyCommand: (kind: string, targetId: string, payload: string) => boolean;
  retryGroupPolicyCommand: (commandId: string) => boolean;
  sendDirectMessage: (destinationNodeId: string, message: string) => boolean;
  selectFile: () => void;
  cancelFileTransfer: () => boolean;
  saveReceivedFile: () => void;
  toggleVoiceNote: () => void;
  playVoiceNote: () => void;
  startLiveVoice: (join: boolean) => void;
  endLiveVoice: () => void;
  createWifiDirectGroup: () => void;
  discoverWifiDirect: () => void;
  connectWifiDirect: (address: string) => void;
  resumeWifiAware: () => void;
  startLocalOnlyHotspot: () => void;
  stopLocalOnlyHotspot: () => void;
  connectWallet: () => void;
  disconnectWallet: () => void;
  sendSolanaDevnetTransfer: (recipientAddress: string, amountSol: string) => boolean;
  getOfflineWalletAddress: () => string;
  copyOfflineWalletAddress: () => boolean;
  sendOfflinePayment: (recipientAddress: string, amountMinor: number) => boolean;
  setOfflineWalletBudget: (enabled: boolean, dailyCap: number, alertPercent: number) => boolean;
  retryPendingOfflinePayments: () => number;
  selectOfflineContent: () => void;
  selectPrivateOfflineContent: (recipientNodeId: string) => void;
  grantPrivateOfflineContent: (id: string, recipientNodeId: string) => boolean;
  revokePrivateOfflineContent: (id: string, recipientNodeId: string) => boolean;
  requestOfflineContent: (id: string) => boolean;
  searchOfflineLibrary: (query: string) => string;
  exportPublicDeviceIdentity: () => void;
  exportGroupMembershipBackup: () => void;
  importGroupMembershipBackup: () => void;
  removeOfflineContent: (id: string) => boolean;
  startOfflineNetwork: () => void;
  stopOfflineNetwork: () => void;
  openOfflinePortal: () => void;
  forgetGroupCredentials: () => void;
  setOnlineIntegrationsEnabled: (enabled: boolean) => void;
  openAndroidAppSettings: () => void;
  sybilReadiness: () => string;
  createDeviceRecoveryCode: () => string;
  redeemDeviceRecoveryCode: (controlPlaneBaseUrl: string, recoveryId: string, code: string) => string;
  listOwnedDevices: () => string;
  approveOwnedDevice: (deviceId: string, fingerprint: string) => string;
  revokeOwnedDevice: (deviceId: string) => string;
  pendingDeviceRevocations: () => string;
  ownedDeviceRevocations: () => string;
  acknowledgeDeviceRevocation: (eventId: string) => string;
  createSignedRelayOffer: (maxBytes: number, legalPolicyVersion: string) => string;
  listRelayOffers: () => string;
  withdrawSignedRelayOffer: (offerId: string) => string;
  publishSignedGatewayCapacity: (quotaBytes: number) => string;
  listGatewayCapacities: () => string;
  allocateSignedGatewayCapacity: (transferId: string, totalBytes: number) => string;
  recordBilateralSettlementConsent: (orderId: string, buyerDeviceId: string, providerDeviceId: string, amountBaseUnits: number, evidenceHash: string) => string;
  recordSignedReceiverUsage: (sessionId: string, transferId: string, bytesAccepted: number, bytesDelivered: number) => string;
  settlementReconciliation: (orderId: string) => string;
  settlementLedger: (orderId: string) => string;
  uploadEncryptedDisputeEvidence: (caseId: string, evidenceId: string, digest: string, ciphertextB64: string, visibleToCsv: string) => string;
  accessEncryptedDisputeEvidence: (caseId: string, evidenceId: string, expiresAt: number) => string;
  submitSignedDisputeAppeal: (caseId: string, appealId: string, evidenceId: string, digest: string) => string;
  replaceTimedOutArbitrationRound: (caseId: string, expectedGeneration: number, proposalId: string, panelCsv: string, endsAtSeconds: number) => string;
  arbitrationRounds: (caseId: string) => string;
};

declare global {
  interface Window {
    MeshNetNative?: NativeBridge;
    MeshNetUI?: {
      onNativeEvent: (event: { message?: string; status?: NativeRuntimeStatus }) => void;
      onSystemBackPressed?: () => boolean;
    };
  }
}

const initialStatus: NativeRuntimeStatus = {
  native: false,
  running: false,
  localNodeId: null,
  onlineIntegrationsEnabled: false,
  walletBusy: false,
  walletAddress: null,
  offlineWalletAddress: null,
  offlineWalletTransfers: [],
  offlineWalletReceipts: [],
  offlineWalletBudget: { enabled: false, dailyCap: 0, spentToday: 0, remaining: 0, alertPercent: 80, alertDue: false, day: '', clockRollbackDetected: false },
  offlineLibrary: [],
  privateFileRecipients: [],
  offlineNetworkRunning: false,
  offlineNodeIp: null,
  offlinePortalUrl: null,
  groupCapabilityStatus: { active: false, optedIn: false, dataTransfersEnabled: false, activeMemberCount: 0, v7ReadyCount: 0, v6OnlyCount: 0, expiredCount: 0, unknownCount: 0, members: [] },
  groupDeliveryProgressStatus: { available: false, reason: 'service_not_connected', rows: [] },
  groupPolicyJournalStatus: { available: false, reason: 'service_not_connected', rows: [] },
  groupPolicyTally: { available: false, reason: 'service_not_connected', proposals: [] },
  authoritativeGovernance: { available: false, reason: 'service_not_connected', proposals: [] },
  internetGatewayStatus: { available: false, reason: 'not_configured', credentialsExpired: true },
  settlementLookup: { available: false, reason: 'not_queried', busy: false },
  groupPolicyFeatures: { available: false, reason: 'service_not_connected' },
  overlayTrafficStatus: { available: false, reason: 'service_not_connected', billable: false, rows: [] },
  e2eeStatus: { configured: false, enabled: false, state: 'DISABLED', detail: 'E2EE is off until explicitly enabled for this group' },
  e2eeInbox: [],
  e2eeOwnedMessages: [],
  globalBridgeStatus: { optedIn: false, enabled: false, ready: false, pendingCount: 0, detail: 'Global bridge is disabled' },
  platform: 'browser',
  recentEvents: [],
};

const actionClass = 'inline-flex min-h-11 items-center justify-center gap-2 rounded-xl border border-slate-700 bg-slate-900 px-3 py-2 text-sm font-medium text-slate-100 transition hover:border-teal-500/60 hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-40';
const primaryClass = 'inline-flex min-h-11 items-center justify-center gap-2 rounded-xl border border-cyan-400/40 bg-cyan-500/15 px-3 py-2 text-sm font-semibold text-cyan-200 transition hover:bg-cyan-500/25 disabled:cursor-not-allowed disabled:opacity-40';

export default function PhoneWorkspace() {
  const [runtime, setRuntime] = useState(initialStatus);
  const [activeTab, setActiveTab] = useState<'home' | 'settings' | 'network' | 'messages' | 'group' | 'library' | 'wallet' | 'activity'>('home');
  const [moreMenuOpen, setMoreMenuOpen] = useState(false);
  const moreMenuOpenRef = useRef(moreMenuOpen);
  const moreMenuButtonRef = useRef<HTMLButtonElement | null>(null);
  const returnFocusToMoreRef = useRef(false);
  const activeTabRef = useRef(activeTab);
  const navigateToTab = (tab: typeof activeTab) => {
    returnFocusToMoreRef.current = ['group', 'wallet', 'settings', 'activity'].includes(tab);
    activeTabRef.current = tab;
    moreMenuOpenRef.current = false;
    setActiveTab(tab);
    setMoreMenuOpen(false);
  };
  const [passphrase, setPassphrase] = useState('');
  const [e2eeControlPlaneUrl, setE2eeControlPlaneUrl] = useState('');
  const e2eeUrlInitialized = useRef(false);
  const [message, setMessage] = useState('');
  const [messageExpirySeconds, setMessageExpirySeconds] = useState('0');
  const [messageEditId, setMessageEditId] = useState('');
  const [managerRegistry, setManagerRegistry] = useState<GroupManagerRegistry>({ isOwner: false, managers: [] });
  const [managerReplacementId, setManagerReplacementId] = useState('');
  const [managerOperationBusy, setManagerOperationBusy] = useState(false);
  const [memberRegistry, setMemberRegistry] = useState<AuthoritativeGroupMemberRegistry>({ available: false, isOwner: false, members: [] });
  const [memberDeviceIdInput, setMemberDeviceIdInput] = useState('');
  const [memberRoleInput, setMemberRoleInput] = useState<'member' | 'manager' | 'arbitrator'>('member');
  const [memberOperationBusy, setMemberOperationBusy] = useState(false);
  const [arbitrationTitle, setArbitrationTitle] = useState('');
  const [arbitrationParties, setArbitrationParties] = useState('');
  const [messageEditText, setMessageEditText] = useState('');
  const [directDestination, setDirectDestination] = useState('');
  const [directMessage, setDirectMessage] = useState('');
  const [wifiAddress, setWifiAddress] = useState('');
  const [offlineRecipient, setOfflineRecipient] = useState('');
  const [privateFileRecipient, setPrivateFileRecipient] = useState('');
  const [libraryQuery, setLibraryQuery] = useState('');
  const [librarySearchResults, setLibrarySearchResults] = useState<Array<{id:string;name:string;size:number;local:boolean;pending:boolean;visibility?:'PUBLIC'|'PRIVATE';ownerId?:string|null}>>([]);
  const [offlineAmount, setOfflineAmount] = useState('');
  const [dailyBudgetCap, setDailyBudgetCap] = useState('');
  const [budgetAlertPercent, setBudgetAlertPercent] = useState('');
  const [solanaRecipient, setSolanaRecipient] = useState('');
  const [solanaAmount, setSolanaAmount] = useState('');
  const [lastEvent, setLastEvent] = useState('Waiting for native runtime');
  const [policyKind, setPolicyKind] = useState('PROPOSAL');
  const [policyTarget, setPolicyTarget] = useState('');
  const [policyPayload, setPolicyPayload] = useState('');
  const [authoritativeProposalTitle, setAuthoritativeProposalTitle] = useState('');
  const [authoritativeProposalDuration, setAuthoritativeProposalDuration] = useState('24');
  const [gatewayQuotaMb, setGatewayQuotaMb] = useState('100');
  const [showGatewayToken, setShowGatewayToken] = useState(false);
  const [settlementOrderPda, setSettlementOrderPda] = useState('');
  const [sybilReadiness, setSybilReadiness] = useState<{ available?: boolean; eligible?: boolean; identityCount?: number; deviceCount?: number; maxDevicesPerOwner?: number; violatingOwnerIds?: string[]; reason?: string }>({});
  const [ownedDevices, setOwnedDevices] = useState<Array<{ deviceId: string; fingerprint: string; generation: number; source: string; deviceState: string }>>([]);
  const [pendingRevocations, setPendingRevocations] = useState<Array<{ eventId: string; deviceId: string; generation: number; signatureVerified: boolean }>>([]);
  const [ownedRevocationStatuses, setOwnedRevocationStatuses] = useState<Array<{
    eventId: string; deviceId: string; generation: number; createdAt: number;
    state: 'PENDING' | 'COMPLETE' | 'NO_RECIPIENTS'; complete: boolean;
    requiredRecipientCount: number; acknowledgedCount: number; pendingCount: number;
    recipients: Array<{ deviceId: string; status: 'PENDING' | 'ACKNOWLEDGED'; acknowledged: boolean; acknowledgedAt: number | null }>;
  }>>([]);
  const [linkedDeviceId, setLinkedDeviceId] = useState('');
  const [linkedDeviceFingerprint, setLinkedDeviceFingerprint] = useState('');
  const [recoveryIdInput, setRecoveryIdInput] = useState('');
  const [recoveryCodeInput, setRecoveryCodeInput] = useState('');
  const [relayMaxMiB, setRelayMaxMiB] = useState('100');
  const [relayPolicyVersion, setRelayPolicyVersion] = useState('v1.legal.notice');
  const [relayOffers, setRelayOffers] = useState<Array<{ offerId: string; providerDeviceId: string; maxBytes: number; expiresAt: number; consentReceiptId: string; state: string }>>([]);
  const [gatewayCapacityMiB, setGatewayCapacityMiB] = useState('100');
  const [gatewayCapacities, setGatewayCapacities] = useState<Array<{ gatewayId: string; quotaBytes: number; assignedBytes: number; expiresAt: number }>>([]);
  const [gatewayTransferId, setGatewayTransferId] = useState('');
  const [gatewayTransferMiB, setGatewayTransferMiB] = useState('10');
  const [settlementBuyerId, setSettlementBuyerId] = useState('');
  const [settlementProviderId, setSettlementProviderId] = useState('');
  const [settlementAmountBaseUnits, setSettlementAmountBaseUnits] = useState('');
  const [settlementEvidenceHash, setSettlementEvidenceHash] = useState('');
  const [settlementProjection, setSettlementProjection] = useState<{ orderId?: string; status?: string; finalizedEventIndexed?: boolean; arithmeticallyBalanced?: boolean; txSignature?: string; financialAcceptance?: string; entries?: Array<{ side?: string; state?: string; amountBaseUnits?: string; ownerDeviceId?: string }> }>({});
  const [receiverSessionId, setReceiverSessionId] = useState('');
  const [receiverTransferId, setReceiverTransferId] = useState('');
  const [receiverBytesAccepted, setReceiverBytesAccepted] = useState('');
  const [receiverBytesDelivered, setReceiverBytesDelivered] = useState('');
  const [disputeCaseId, setDisputeCaseId] = useState('');
  const [disputeEvidenceId, setDisputeEvidenceId] = useState('');
  const [disputeDigest, setDisputeDigest] = useState('');
  const [disputeCiphertext, setDisputeCiphertext] = useState('');
  const [disputeVisibleTo, setDisputeVisibleTo] = useState('');
  const [disputeAppealId, setDisputeAppealId] = useState('');
  const [arbitrationGeneration, setArbitrationGeneration] = useState('1');
  const [replacementProposalId, setReplacementProposalId] = useState('');
  const [replacementPanel, setReplacementPanel] = useState('');
  const [replacementDeadline, setReplacementDeadline] = useState('');
  const [arbitrationRounds, setArbitrationRounds] = useState<Array<{ round: number; state: string; quorum: number; yes: number; no: number; missing: number; generation: number }>>([]);
  const native = typeof window !== 'undefined' ? window.MeshNetNative : undefined;

  useEffect(() => {
    activeTabRef.current = activeTab;
  }, [activeTab]);

  useEffect(() => {
    moreMenuOpenRef.current = moreMenuOpen;
  }, [moreMenuOpen]);

  useEffect(() => {
    if (!returnFocusToMoreRef.current) return;
    returnFocusToMoreRef.current = false;
    moreMenuButtonRef.current?.focus();
  }, [activeTab, moreMenuOpen]);

  useEffect(() => {
    if (!moreMenuOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      moreMenuOpenRef.current = false;
      setMoreMenuOpen(false);
      moreMenuButtonRef.current?.focus();
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [moreMenuOpen]);

  const refresh = () => {
    try {
      if (window.MeshNetNative) {
        const parsed = JSON.parse(window.MeshNetNative.getRuntimeStatus()) as NativeRuntimeStatus;
        setRuntime(parsed);
        if (!e2eeUrlInitialized.current && parsed.e2eeStatus?.controlPlaneUrl) { setE2eeControlPlaneUrl(parsed.e2eeStatus.controlPlaneUrl); e2eeUrlInitialized.current = true; }
      }
    } catch {
      setLastEvent('Could not read native runtime status');
    }
  };

  useEffect(() => {
    window.MeshNetUI = {
      onNativeEvent: (event) => {
        if (event.status) {
          setRuntime(event.status);
          const controlPlaneUrl = event.status.e2eeStatus?.controlPlaneUrl;
          if (!e2eeUrlInitialized.current && controlPlaneUrl) {
            setE2eeControlPlaneUrl(controlPlaneUrl);
            e2eeUrlInitialized.current = true;
          }
        } else {
          refresh();
        }
        if (event.message) setLastEvent(event.message);
      },
      onSystemBackPressed: () => {
        if (moreMenuOpenRef.current) {
          moreMenuOpenRef.current = false;
          setMoreMenuOpen(false);
          moreMenuButtonRef.current?.focus();
          return true;
        }
        if (activeTabRef.current !== 'home') {
          navigateToTab('home');
          return true;
        }
        return false;
      },
    };
    refresh();
    const onVisible = () => refresh();
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      document.removeEventListener('visibilitychange', onVisible);
      delete window.MeshNetUI;
    };
  }, []);

  const canSend = runtime.native && runtime.running && message.trim().length > 0 &&
    new TextEncoder().encode(message).length <= 120;
  const onlineDescription = runtime.onlineIntegrationsEnabled
    ? 'Enabled by you. Wallet authorization and native SOL transfers are limited to Solana Devnet.'
    : 'Disabled. Local mesh, messaging and file transfer remain available.';

  return (
    <section className="w-full meshnet-control mn-workspace flex flex-col gap-5">
      <header className="mn-workspace-header">
        <div className="mn-heading">
          <div className="mn-brand-mark"><SmartphoneIcon /></div>
          <div className="min-w-0">
            <p className="mn-eyebrow">PRIVATE NETWORK · OFFLINE FIRST</p>
            <h2>MeshNet</h2>
            <p className="mn-heading-subtitle">Your devices, connected directly.</p>
          </div>
        </div>
        <span className={'mn-runtime-pill ' + (runtime.native ? 'is-native' : 'is-browser')}>
          <span className="mn-status-dot" />
          {runtime.native ? (runtime.running ? 'Mesh active' : 'Android app') : 'Browser preview'}
        </span>
      </header>

      <div className="mn-overview">
        <div className={'mn-overview-card mn-session-card ' + (runtime.running ? 'is-running' : 'is-stopped')}>
          <div className="mn-overview-icon"><Radio aria-hidden="true" /></div>
          <div className="min-w-0">
            <span className="mn-card-label">LOCAL MESH</span>
            <strong>{runtime.running ? 'Connected and running' : runtime.native ? 'Not connected yet' : 'Android app required'}</strong>
            <span className="mn-card-detail">{runtime.running ? 'Nearby discovery and local messaging are available.' : 'Start a session to connect with nearby devices.'}</span>
          </div>
        </div>
        <div className="mn-overview-card mn-security-card">
          <div className="mn-overview-icon"><ShieldCheck aria-hidden="true" /></div>
          <div className="min-w-0">
            <span className="mn-card-label">DEVICE IDENTITY</span>
            <strong>{runtime.native && runtime.localNodeId ? 'This device is identified' : 'Available in the Android app'}</strong>
            <span className="mn-card-detail">Group end-to-end encryption is optional and is never enabled silently.</span>
          </div>
        </div>
      </div>

      {!runtime.native && (
        <div className="mn-preview-notice" role="note">
          <ShieldCheck aria-hidden="true" />
          <p><strong>Preview mode.</strong> You can explore the interface here, but Bluetooth, Wi-Fi and device actions are available only in the installed Android app.</p>
        </div>
      )}

      <div className="mn-navigation-wrap">
        <nav aria-label="Main sections" className="mn-nav">
          {[
            { id: 'home', label: 'Home', icon: Home },
            { id: 'messages', label: 'Messages', icon: MessageCircle },
            { id: 'network', label: 'Network', icon: Radio },
            { id: 'library', label: 'Files', icon: FolderOpen },
          ].map((tab) => {
            const TabIcon = tab.icon;
            return (
              <button
                key={tab.id}
                type="button"
                aria-current={activeTab === tab.id ? 'page' : undefined}
                onClick={() => navigateToTab(tab.id as typeof activeTab)}
                className={'mn-nav-item ' + (activeTab === tab.id ? 'is-active' : '')}
              >
                <TabIcon aria-hidden="true" />
                <span>{tab.label}</span>
              </button>
            );
          })}
          <button
            ref={moreMenuButtonRef}
            type="button"
            aria-expanded={moreMenuOpen}
            aria-controls="meshnet-more-menu"
            aria-label={
              ['group', 'wallet', 'settings', 'activity'].includes(activeTab)
                ? `More sections, current section ${activeTab === 'group' ? 'Group & safety' : activeTab === 'wallet' ? 'Wallet' : activeTab === 'settings' ? 'Settings' : 'Activity'}`
                : 'More sections'
            }
            aria-current={['group', 'wallet', 'settings', 'activity'].includes(activeTab) ? 'page' : undefined}
            onClick={() => {
              const nextOpen = !moreMenuOpenRef.current;
              moreMenuOpenRef.current = nextOpen;
              setMoreMenuOpen(nextOpen);
            }}
            className={'mn-nav-item mn-more-button ' + (['group', 'wallet', 'settings', 'activity'].includes(activeTab) ? 'is-active' : '')}
          >
            <MoreHorizontal aria-hidden="true" />
            <span>More</span>
          </button>
        </nav>
        {moreMenuOpen && (
          <div id="meshnet-more-menu" className="mn-more-menu" role="group" aria-label="More MeshNet sections">
            {[
              { id: 'group', label: 'Group & safety', icon: Users, description: 'Members, trust and governance' },
              { id: 'wallet', label: 'Wallet', icon: Wallet, description: 'Local vouchers and optional Devnet' },
              { id: 'settings', label: 'Settings', icon: Settings2, description: 'Privacy, permissions and recovery' },
              { id: 'activity', label: 'Activity', icon: Activity, description: 'Recent actions and diagnostics' },
            ].map((tab) => {
              const TabIcon = tab.icon;
              return (
                <button key={tab.id} type="button" aria-current={activeTab === tab.id ? 'page' : undefined} onClick={() => navigateToTab(tab.id as typeof activeTab)}
                  className={'mn-more-item ' + (activeTab === tab.id ? 'is-active' : '')}>
                  <TabIcon aria-hidden="true" />
                  <span><strong>{tab.label}</strong><small>{tab.description}</small></span>
                  <ChevronRight aria-hidden="true" />
                </button>
              );
            })}
          </div>
        )}
      </div>

      <div className="mn-section-context" aria-live="polite">
        <span className="mn-context-label">LATEST UPDATE</span>
        <span className="mn-context-message">{lastEvent}</span>
      </div>

      <div hidden={activeTab !== 'settings'} className="space-y-3">
        <section className="space-y-2 rounded-2xl border border-teal-500/25 bg-gradient-to-br from-teal-500/10 via-slate-950/70 to-slate-950 p-4">
          <div className="flex items-center gap-2 text-sm font-semibold text-white"><Settings2 className="h-4 w-4 text-cyan-400" /> App settings</div>
          <p className="text-sm leading-relaxed text-slate-300">Choose how this phone connects and what permissions MeshNet can use. Local messaging and file sharing do not require optional Internet integrations.</p>
          <p className="text-xs leading-relaxed text-slate-400">Options are available when their requirements are met. Group encryption and relay preferences can be changed only while this phone is joined to a running local mesh. MeshNet will not silently grant Android permissions, connect a wallet, or enable public relaying.</p>
        </section>

        <section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <h3 className="text-sm font-semibold text-white">Device access and permissions</h3>
          <p className="text-xs leading-relaxed text-slate-400">Android manages nearby-device, Bluetooth, Wi-Fi, microphone, camera, notification and VPN permissions. Open the system page to review or change them.</p>
          <button type="button" className={actionClass} disabled={!runtime.native} onClick={() => native?.openAndroidAppSettings()}>Open Android app permissions</button>
          {!runtime.native && <p className="text-xs text-amber-200">Install and open the Android APK to manage phone permissions.</p>}
        </section>

        <section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <h3 className="text-sm font-semibold text-white">Privacy and connections</h3>
          <label className="flex items-start gap-3 text-sm text-slate-200">
            <input type="checkbox" className="mt-1 h-4 w-4 accent-cyan-400" checked={runtime.onlineIntegrationsEnabled}
              disabled={!runtime.native} onChange={(event) => {
                const enabled = event.target.checked;
                setRuntime(current => ({ ...current, onlineIntegrationsEnabled: enabled }));
                native?.setOnlineIntegrationsEnabled(enabled);
                setLastEvent(enabled ? 'Optional online integrations enabled' : 'Optional online integrations disabled');
              }} />
            <span>Allow optional online integrations
              <span className="mt-1 block text-xs leading-relaxed text-slate-400">{onlineDescription}</span>
            </span>
          </label>
          <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="text-sm font-medium text-slate-200">Global mesh bridge</div>
                <p className="mt-1 text-xs leading-relaxed text-slate-400">{runtime.globalBridgeStatus.detail}</p>
              </div>
              <button type="button" className={runtime.globalBridgeStatus.optedIn ? actionClass : primaryClass}
                disabled={!runtime.native || !runtime.running || (!runtime.globalBridgeStatus.optedIn && (!runtime.e2eeStatus.enabled || !runtime.e2eeStatus.configured))}
                onClick={() => {
                  const enabled = !runtime.globalBridgeStatus.optedIn;
                  const ok = native?.setGlobalBridgeEnabled(enabled) === true;
                  setLastEvent(ok ? (enabled ? 'Global mesh bridge enabled on this device' : 'Global mesh bridge disabled on this device') : 'Global bridge prerequisites are not ready');
                  refresh();
                }}>
                {runtime.globalBridgeStatus.optedIn ? 'Disable bridge' : 'Enable bridge'}
              </button>
            </div>
            <p className="mt-2 text-xs text-slate-400">{runtime.globalBridgeStatus.pendingCount} pending item(s). Enabling this option requires a running mesh, configured HTTPS control plane and active group E2EE.</p>
          </div>
        </section>

        <section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <h3 className="text-sm font-semibold text-white">Security and experimental features</h3>
          <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="text-sm font-medium text-slate-200">End-to-end encryption</div>
                <p className="mt-1 text-xs leading-relaxed text-slate-400">{runtime.e2eeStatus.detail}</p>
              </div>
              <button type="button" className={runtime.e2eeStatus.enabled ? actionClass : primaryClass}
                disabled={!runtime.native || !runtime.running || (!runtime.e2eeStatus.enabled && !runtime.e2eeStatus.configured)}
                onClick={() => {
                  const enabled = !runtime.e2eeStatus.enabled;
                  const ok = native?.setGroupE2eeEnabled(enabled) === true;
                  setLastEvent(ok ? (enabled ? 'Group E2EE setup requested' : 'Group E2EE disabled on this device') : 'E2EE requirements are not ready');
                  refresh();
                }}>
                {runtime.e2eeStatus.enabled ? 'Disable E2EE here' : 'Prepare E2EE'}
              </button>
            </div>
            <p className="mt-2 text-xs text-slate-400">Enabling group encryption requires a running group and configured security service. It remains off until the group devices are ready.</p>
          </div>

          <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="text-sm font-medium text-slate-200">Experimental group delivery (v7)</div>
                <p className="mt-1 text-xs leading-relaxed text-slate-400">{runtime.groupCapabilityStatus.reason || 'Optional protocol path; readiness is checked per group member.'}</p>
              </div>
              <button type="button" className={runtime.groupCapabilityStatus.optedIn ? actionClass : primaryClass}
                disabled={!runtime.native || !runtime.running}
                onClick={() => {
                  const enabled = !runtime.groupCapabilityStatus.optedIn;
                  const ok = native?.setExperimentalGroupDeliveryEnabled(enabled) === true;
                  setLastEvent(ok ? (enabled ? 'Experimental v7 delivery opted in' : 'Experimental v7 delivery disabled') : 'Could not change experimental delivery');
                  refresh();
                }}>
                {runtime.groupCapabilityStatus.optedIn ? 'Disable v7' : 'Enable v7'}
              </button>
            </div>
            <p className="mt-2 text-xs text-amber-200/80">This is an opt-in experimental path. It does not silently replace the established message protocol.</p>
          </div>
        </section>

        <section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <h3 className="text-sm font-semibold text-white">Device data and recovery</h3>
          <p className="text-xs leading-relaxed text-slate-400">Export your public device identity for linking or recovery. Never share private keys or group passphrases.</p>
          <button type="button" className={actionClass} disabled={!runtime.native} onClick={() => native?.exportPublicDeviceIdentity()}>Export public device identity</button>
          <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950/70 p-3">
            <h4 className="text-sm font-semibold text-slate-200">Group membership history backup</h4>
            <p className="text-xs leading-relaxed text-slate-400">Export or restore the active group's signed JOIN/LEAVE history using a separate passphrase. This contains no private keys, group password, messages or sync cursors, and it does not authorize this device or restore membership rights.</p>
            <div className="grid grid-cols-2 gap-2">
              <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.exportGroupMembershipBackup()}>Export encrypted history</button>
              <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.importGroupMembershipBackup()}>Restore history</button>
            </div>
          </div>
          <div className="border-t border-slate-800 pt-3">
            <button type="button" className="min-h-12 w-full rounded-lg border border-rose-500/40 px-3 text-sm font-semibold text-rose-200"
              disabled={!runtime.native} onClick={() => native?.forgetGroupCredentials()}>Forget this device's group credentials and queued data</button>
            <p className="mt-2 text-xs leading-relaxed text-amber-200/80">This destructive action removes saved group credentials and local group queue/history data on this phone. Android asks for confirmation before deletion.</p>
          </div>
        </section>

        <section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <h3 className="text-sm font-semibold text-white">Quick access</h3>
          <div className="grid grid-cols-2 gap-2">
            <button type="button" className={actionClass} onClick={() => navigateToTab('network')}>Network setup</button>
            <button type="button" className={actionClass} onClick={() => navigateToTab('group')}>Group and safety</button>
            <button type="button" className={actionClass} onClick={() => navigateToTab('wallet')}>Wallet tools</button>
            <button type="button" className={actionClass} onClick={() => navigateToTab('activity')}>Activity and diagnostics</button>
          </div>
        </section>
      </div>

      <div hidden={activeTab !== 'home'} className="mn-home-page">
        <section className="mn-home-hero">
          <div className="mn-hero-copy">
            <p className="mn-eyebrow">YOUR MESH, AT A GLANCE</p>
            <h3>{runtime.running ? 'Your local mesh is running' : 'Bring your nearby devices together'}</h3>
            <p>{runtime.running
              ? 'Your device is part of a local network. Open a conversation or share a file with people in your mesh.'
              : 'Start a private local network to message nearby devices and share files without depending on a cloud messaging service.'}</p>
            <div className="mn-hero-actions">
              <button type="button" className="mn-primary-action" onClick={() => navigateToTab('network')}>
                {runtime.running ? 'Manage network' : 'Set up your mesh'}
                <ChevronRight aria-hidden="true" />
              </button>
              <button type="button" className="mn-secondary-action" onClick={() => navigateToTab('messages')}>
                Open messages
              </button>
            </div>
          </div>
          <div className="mn-network-art" aria-hidden="true">
            <span className="mn-network-ring mn-ring-one" />
            <span className="mn-network-ring mn-ring-two" />
            <span className="mn-network-center"><Network /></span>
            <span className="mn-network-node mn-node-one" />
            <span className="mn-network-node mn-node-two" />
            <span className="mn-network-node mn-node-three" />
          </div>
        </section>

        <section className="mn-home-section">
          <div className="mn-section-heading">
            <div><p className="mn-eyebrow">PICK UP WHERE YOU LEFT OFF</p><h3>Quick actions</h3></div>
          </div>
          <div className="mn-shortcut-grid">
            <button type="button" className="mn-shortcut" onClick={() => navigateToTab('messages')}>
              <span className="mn-shortcut-icon is-blue"><MessageCircle aria-hidden="true" /></span>
              <span className="mn-shortcut-copy"><strong>Messages</strong><small>Chat with people in your mesh</small></span>
              <ChevronRight aria-hidden="true" className="mn-shortcut-arrow" />
            </button>
            <button type="button" className="mn-shortcut" onClick={() => navigateToTab('library')}>
              <span className="mn-shortcut-icon is-teal"><FolderOpen aria-hidden="true" /></span>
              <span className="mn-shortcut-copy"><strong>Share files</strong><small>Find or publish local content</small></span>
              <ChevronRight aria-hidden="true" className="mn-shortcut-arrow" />
            </button>
            <button type="button" className="mn-shortcut" onClick={() => navigateToTab('group')}>
              <span className="mn-shortcut-icon is-violet"><Users aria-hidden="true" /></span>
              <span className="mn-shortcut-copy"><strong>Group & safety</strong><small>Manage members and trust</small></span>
              <ChevronRight aria-hidden="true" className="mn-shortcut-arrow" />
            </button>
            <button type="button" className="mn-shortcut" onClick={() => navigateToTab('wallet')}>
              <span className="mn-shortcut-icon is-amber"><Wallet aria-hidden="true" /></span>
              <span className="mn-shortcut-copy"><strong>Local wallet</strong><small>Review vouchers and limits</small></span>
              <ChevronRight aria-hidden="true" className="mn-shortcut-arrow" />
            </button>
          </div>
        </section>

        <section className="mn-home-section">
          <div className="mn-section-heading"><div><p className="mn-eyebrow">DEVICE CHECK</p><h3>Connection status</h3></div></div>
          <div className="mn-readiness-grid">
            <div className="mn-readiness-item">
              <span className={'mn-readiness-dot ' + (runtime.native ? 'is-good' : 'is-waiting')} />
              <span><strong>Android app</strong><small>{runtime.native ? 'Installed and available' : 'Required for device actions'}</small></span>
            </div>
            <div className="mn-readiness-item">
              <span className={'mn-readiness-dot ' + (runtime.running ? 'is-good' : 'is-waiting')} />
              <span><strong>Local mesh</strong><small>{runtime.running ? 'Session running' : 'Start a session to connect'}</small></span>
            </div>
            <div className="mn-readiness-item">
              <span className={'mn-readiness-dot ' + (runtime.e2eeStatus.enabled ? 'is-good' : 'is-neutral')} />
              <span><strong>Group encryption</strong><small>{runtime.e2eeStatus.enabled ? 'Enabled for this group' : 'Optional · currently off'}</small></span>
            </div>
          </div>
        </section>

        <details className="mn-help-disclosure">
          <summary>How MeshNet works</summary>
          <div className="mn-help-content">
            <p><strong>Offline-first:</strong> nearby devices can communicate directly over supported local radios. A central messaging server is not required for local messaging.</p>
            <p><strong>Your privacy:</strong> online integrations, global relaying and experimental delivery stay off until you explicitly enable them.</p>
            <p><strong>Device identity:</strong> a device key identifies this installation; it does not prove a real-world person's identity.</p>
          </div>
        </details>
      </div>

      <div hidden={activeTab !== 'network'}>
      <div className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Power className="h-4 w-4 text-cyan-400" /> Start or stop your local mesh</div>
        <p className="text-xs leading-relaxed text-slate-400">This turns nearby-device discovery and local messaging on or off for this phone. It does not turn on public Internet sharing.</p>
        <label className="block text-xs text-slate-400" htmlFor="mesh-passphrase">Group passphrase (24+ characters, same on each device)</label>
        <input id="mesh-passphrase" type="password" autoComplete="new-password" value={passphrase}
          onChange={(event) => setPassphrase(event.target.value)} placeholder="Leave blank to reuse the saved key"
          className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
        {passphrase.length > 0 && passphrase.length < 24 && (
          <p className="text-xs text-amber-200">Enter at least 24 characters, or clear this field to reuse the saved group key. Existing group data is kept when a passphrase is rejected.</p>
        )}
        <div className="grid grid-cols-2 gap-2">
          <button className={primaryClass} disabled={!runtime.native || (passphrase.length > 0 && passphrase.length < 24)} onClick={() => { native?.startMesh(passphrase); setPassphrase(''); }}>
            <Radio className="h-4 w-4" /> Start / resume
          </button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.stopMesh()}>
            <Power className="h-4 w-4" /> Stop mesh
          </button>
          <button className={actionClass + ' col-span-2'} disabled={!runtime.native}
            onClick={() => native?.forgetGroupCredentials()}>
            Reset saved group credentials and message queue
          </button>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">The passphrase is sent directly to Android and is not saved in the web dashboard or browser storage. Use the same strong passphrase on phones that should join the same group. Leave it blank only when you want to reuse credentials already saved on this device.</p>
      </div>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: export device identity proof</summary><div className="mt-2 space-y-3"><section className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="text-sm font-semibold text-white">Device identity proof</div>
        <p className="text-xs leading-relaxed text-slate-400">Export an AES-256-GCM encrypted, passphrase-protected proof containing the signed public key and device fingerprint. The non-exportable Android Keystore private key is never copied.</p>
        <button type="button" className={actionClass} disabled={!runtime.native}
          onClick={() => native?.exportPublicDeviceIdentity()}>Export encrypted public identity</button>
      </section></div></details>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: private overlay traffic diagnostics</summary><div className="mt-2 space-y-3"><section className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2"><h3 className="text-sm font-semibold text-white">Private overlay traffic</h3><span className="rounded-md border border-slate-700 px-2 py-1 text-xs text-slate-400">diagnostic · not billable</span></div>
        {!runtime.overlayTrafficStatus.available ? (
          <p className="text-xs text-slate-400">Traffic counters unavailable: {runtime.overlayTrafficStatus.reason || 'start a group session'}</p>
        ) : (
          <>
            <div className="grid grid-cols-2 gap-2">
              <div className="rounded-lg border border-slate-800 bg-slate-950 p-2"><div className="text-xs text-slate-400">Recent payload uploaded</div><div className="mt-1 text-lg font-semibold text-slate-100">{((runtime.overlayTrafficStatus.recentBytesUp ?? 0) / 1048576).toFixed(2)} MB</div></div>
              <div className="rounded-lg border border-slate-800 bg-slate-950 p-2"><div className="text-xs text-slate-400">Recent payload delivered</div><div className="mt-1 text-lg font-semibold text-slate-100">{((runtime.overlayTrafficStatus.recentBytesDown ?? 0) / 1048576).toFixed(2)} MB</div></div>
            </div>
            <p className="text-xs leading-relaxed text-slate-400">Counts one logical private IPv4 overlay packet after durable queue acceptance or successful TUN delivery. Retries and transport overhead are excluded. This is not public Internet gateway usage or payment-grade accounting.</p>
            {runtime.overlayTrafficStatus.rows.slice(0, 5).map((row) => <div key={`${row.peerId}:${row.sessionId}`} className="flex justify-between gap-2 text-xs text-slate-400"><span className="min-w-0 break-all font-mono">{row.peerId}</span><span className="shrink-0">↑ {row.bytesUp} B · ↓ {row.bytesDown} B</span></div>)}
          </>
        )}
      </section></div></details>
      </div>

      

      <div hidden={activeTab !== 'network'}>
        <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Group protocol compatibility and experimental delivery</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <div className="flex items-start justify-between gap-3">
            <div>
              <h3 className="text-sm font-semibold text-white">Group protocol compatibility</h3>
              <p className="mt-1 text-xs leading-relaxed text-slate-400">Signed, short-lived capability previews from the current ACTIVE membership roster.</p>
            </div>
            <span className={`rounded-lg border px-2 py-1 text-xs font-semibold ${runtime.groupCapabilityStatus.dataTransfersEnabled ? 'border-emerald-500/30 bg-emerald-500/5 text-emerald-200' : 'border-amber-500/30 bg-amber-500/5 text-amber-200'}`}>{runtime.groupCapabilityStatus.dataTransfersEnabled ? 'v7 READY' : 'v7 gated'}</span>
          </div>
          {!runtime.groupCapabilityStatus.active ? (
            <p className="rounded-lg border border-slate-800 bg-slate-950 p-3 text-xs text-slate-400">Start the mesh to inspect the active group capability inventory.</p>
          ) : (
            <>
              <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
                {[
                  ['Other active members', runtime.groupCapabilityStatus.activeMemberCount],
                  ['v7 advertised', runtime.groupCapabilityStatus.v7ReadyCount],
                  ['v6 preview', runtime.groupCapabilityStatus.v6OnlyCount],
                  ['Expired', runtime.groupCapabilityStatus.expiredCount],
                  ['Not observed', runtime.groupCapabilityStatus.unknownCount],
                ].map(([label, count]) => <div key={label} className="rounded-lg border border-slate-800 bg-slate-950 p-2"><div className="text-xs text-slate-400">{label}</div><div className="mt-1 text-lg font-semibold text-slate-100">{count}</div></div>)}
              </div>
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-slate-800 bg-slate-950 p-3">
                <div className="min-w-0 flex-1">
                  <div className="text-xs font-semibold text-white">Experimental reliable group delivery (v7)</div>
                  <p className="mt-1 text-xs leading-relaxed text-slate-400">Opt in on every participating device. Sending is blocked unless every recorded ACTIVE recipient has a fresh signed profile. No automatic v6 downgrade.</p>
                  <p className="mt-1 text-xs leading-relaxed text-amber-200/90">Experimental only: payloads still use the shared group key. This is not per-device end-to-end encryption, has no forward secrecy/ratchet, and has not passed independent cryptographic review. Do not use for highly sensitive content.</p>
                </div>
                <button type="button" className={runtime.groupCapabilityStatus.optedIn ? actionClass : primaryClass}
                  disabled={!runtime.native || !runtime.running}
                  onClick={() => { const ok = native?.setExperimentalGroupDeliveryEnabled(!runtime.groupCapabilityStatus.optedIn) === true; if (ok) refresh(); }}>
                  {runtime.groupCapabilityStatus.optedIn ? 'Turn off v7' : 'Opt in to v7'}
                </button>
              </div>
              <p className="text-xs leading-relaxed text-amber-100/80">{runtime.groupCapabilityStatus.reason || 'Capability inventory is read-only until local opt-in and mutual readiness are confirmed.'}</p>
              {runtime.groupCapabilityStatus.members.length > 0 ? (
                <ul className="divide-y divide-slate-800 rounded-lg border border-slate-800 bg-slate-950 px-3">
                  {runtime.groupCapabilityStatus.members.map((member) => <li key={member.memberId} className="flex items-center justify-between gap-3 py-2 text-xs">
                    <span className="min-w-0 break-all font-mono text-slate-300">{member.memberId}</span>
                    <span className={`shrink-0 ${member.state === 'V7_READY' ? 'text-emerald-300' : member.state === 'EXPIRED' ? 'text-rose-300' : 'text-amber-200'}`}>
                      {member.state === 'V6_ONLY' ? 'v6 preview' : member.state === 'V7_READY' ? (runtime.groupCapabilityStatus.dataTransfersEnabled ? 'v7 ready' : 'v7 advertised · waiting') : member.state === 'EXPIRED' ? 'expired' : member.state === 'KEY_CHANGED' ? 'key changed' : 'unknown'}
                    </span>
                  </li>)}
                </ul>
              ) : <p className="text-xs text-slate-400">No other ACTIVE members are present in the local roster.</p>}
            </>
          )}
        </section></div></details>
      </div>

<div hidden={activeTab !== 'group'}>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: configure end-to-end encrypted group messaging</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-3">
          <div className="text-sm font-semibold text-white"><ShieldCheck className="mr-2 inline h-4 w-4 text-cyan-300" /> End-to-end encrypted group messaging</div>
          <span className={`rounded-lg border px-2 py-1 text-xs font-semibold ${runtime.e2eeStatus.enabled ? 'border-emerald-500/30 bg-emerald-500/5 text-emerald-200' : runtime.e2eeStatus.state === 'BLOCKED' || runtime.e2eeStatus.state === 'DEGRADED' ? 'border-rose-500/30 bg-rose-500/5 text-rose-200' : 'border-amber-500/30 bg-amber-500/5 text-amber-100'}`}>{runtime.e2eeStatus.enabled ? 'E2EE ON' : runtime.e2eeStatus.state}</span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">Olm Double Ratchet for device-to-device sessions and Megolm epochs for group messages. Every ACTIVE device must publish authenticated identity keys and a one-time prekey. Any membership change rotates the group epoch before the next encrypted send. No automatic fallback is allowed.</p>
        <label className="block text-xs text-slate-400" htmlFor="e2ee-control-plane">Control-plane HTTPS origin</label>
        <input id="e2ee-control-plane" type="url" inputMode="url" autoComplete="url" value={e2eeControlPlaneUrl}
          onChange={(event) => { setE2eeControlPlaneUrl(event.target.value); e2eeUrlInitialized.current = true; }} placeholder="https://meshnet.example.com"
          className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
        <div className="grid grid-cols-2 gap-2">
          <button type="button" className={actionClass} disabled={!runtime.native || !e2eeControlPlaneUrl.trim()}
            onClick={() => { const ok = native?.configureE2eeControlPlane(e2eeControlPlaneUrl.trim()) === true; setLastEvent(ok ? 'E2EE control-plane origin saved' : 'Could not save E2EE HTTPS origin'); refresh(); }}>Save endpoint</button>
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || !runtime.e2eeStatus.configured || runtime.e2eeStatus.enabled || runtime.e2eeStatus.state === 'INITIALIZING'}
            onClick={() => { const ok = native?.setGroupE2eeEnabled(true) === true; setLastEvent(ok ? 'E2EE setup started; waiting for every group device' : 'E2EE setup could not start; configure HTTPS and start the mesh'); refresh(); }}>Prepare / enable E2EE</button>
          <button type="button" className={actionClass + ' col-span-2'} disabled={!runtime.native || !runtime.running || !runtime.e2eeStatus.enabled}
            onClick={() => { const ok = native?.setGroupE2eeEnabled(false) === true; setLastEvent(ok ? 'E2EE disabled locally; existing ciphertext remains unchanged' : 'E2EE could not be disabled'); refresh(); }}>Disable on this device</button>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">State: {runtime.e2eeStatus.detail || 'No status available'} · {runtime.e2eeStatus.nativeProvider || 'native provider not loaded'}</p>
        <div className="rounded-lg border border-slate-700 bg-slate-950/70 p-3 space-y-2">
          <div className="flex items-center justify-between gap-2">
            <div className="text-xs font-semibold text-white">Global mesh bridge</div>
            <span className={`rounded-md border px-2 py-1 text-xs ${runtime.globalBridgeStatus.ready ? 'border-emerald-500/30 text-emerald-200' : 'border-slate-700 text-slate-400'}`}>{runtime.globalBridgeStatus.ready ? 'READY' : runtime.globalBridgeStatus.optedIn ? (runtime.globalBridgeStatus.enabled ? 'WAITING' : 'PAUSED') : 'OFF'}</span>
          </div>
          <p className="text-xs leading-relaxed text-slate-400">Opt in on each device that may relay between a local radio mesh and the HTTPS control plane. Only Olm/Megolm-encrypted frames and signed route advertisements are relayed; this does not create satellite connectivity or a general-purpose Internet gateway.</p>
          <button type="button" className={runtime.globalBridgeStatus.optedIn ? actionClass : primaryClass}
            disabled={!runtime.native || !runtime.running || (runtime.globalBridgeStatus.optedIn ? false : (!runtime.e2eeStatus.enabled || !runtime.e2eeStatus.configured))}
            onClick={() => { const enabled = !runtime.globalBridgeStatus.optedIn; const ok = native?.setGlobalBridgeEnabled(enabled) === true; setLastEvent(ok ? (enabled ? 'Global mesh bridge enabled on this device' : 'Global mesh bridge opt-in removed on this device') : 'Global bridge requires a running mesh, configured HTTPS and enabled group E2EE'); refresh(); }}>
            {runtime.globalBridgeStatus.optedIn ? 'Disable global bridge' : 'Enable global bridge'}
          </button>
          <p className="text-xs leading-relaxed text-slate-400">{runtime.globalBridgeStatus.detail} · {runtime.globalBridgeStatus.pendingCount} pending</p>
        </div>
      </section></div></details>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: local signed governance journal</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Users className="h-4 w-4 text-cyan-400" /> Signed group governance journal</div>
        <p className="text-xs leading-relaxed text-slate-400">Proposals, votes, reports, appeals, arbitration signals and endorsements are signed by the device key, sent through the authenticated group overlay and stored in the group-scoped encrypted journal. Rebroadcast is best-effort; the journal does not yet have per-member delivery acknowledgements.</p>
        <label className="block text-xs text-slate-400" htmlFor="policy-kind">Record type</label>
        <select id="policy-kind" value={policyKind} onChange={(event) => setPolicyKind(event.target.value)} className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white">
          {['PROPOSAL','VOTE','REPORT','APPEAL','ARBITRATION_VOTE','ENDORSEMENT','REPUTATION_SIGNAL'].map((kind) => <option key={kind} value={kind}>{kind.replaceAll('_',' ')}</option>)}
        </select>
        <label className="block text-xs text-slate-400" htmlFor="policy-target">Target ID (optional for proposals)</label>
        <input id="policy-target" value={policyTarget} onChange={(event) => setPolicyTarget(event.target.value)} maxLength={64} placeholder="Proposal, report or member ID" className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white" />
        <label className="block text-xs text-slate-400" htmlFor="policy-payload">Public record / vote / evidence digest</label>
        <textarea id="policy-payload" value={policyPayload} onChange={(event) => setPolicyPayload(event.target.value)} rows={3} maxLength={2048} placeholder={policyKind === 'REPORT' || policyKind === 'APPEAL' ? 'evidence-sha256:<64 lowercase hex characters>' : policyKind === 'VOTE' || policyKind === 'ARBITRATION_VOTE' ? 'YES, NO or ABSTAIN' : policyKind === 'ENDORSEMENT' ? 'signal:evidence-sha256:<64 lowercase hex characters>' : policyKind === 'REPUTATION_SIGNAL' ? 'signal:<-5..5>:evidence-sha256:<64 lowercase hex characters>' : 'Enter a short, auditable statement.'} className="w-full rounded-lg border border-slate-700 bg-slate-950 p-3 text-sm text-white" />
        <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || !policyPayload.trim()} onClick={() => {
          const sent = native?.publishGroupPolicyCommand(policyKind, policyTarget.trim(), policyPayload.trim()) === true;
          setLastEvent(sent ? 'Signed policy command saved to the group journal' : 'Policy command was not saved');
          if (sent) { setPolicyPayload(''); refresh(); }
        }}>Sign and store record</button>
        <p className="text-xs leading-relaxed text-amber-100/80">This is a signed replicated event log, not global consensus: it cannot change owner/manager/member roles or finalize arbitration. Reports and appeals should include evidence hashes only, not private files, passwords, seed phrases or keys.</p>
      </section></div></details>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: group proposals and voting</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-sm font-semibold text-white">Server-recorded signed group proposals</h3>
          <span className={`rounded-md border px-2 py-1 text-xs ${runtime.authoritativeGovernance.busy ? 'border-amber-500/30 text-amber-200' : runtime.authoritativeGovernance.available ? 'border-emerald-500/30 text-emerald-200' : 'border-slate-700 text-slate-400'}`}>
            {runtime.authoritativeGovernance.busy ? runtime.authoritativeGovernance.operation || 'SYNCING' : runtime.authoritativeGovernance.available ? 'CONTROL PLANE' : 'NOT LOADED'}
          </span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">These proposals and immutable votes are stored by the signed HTTPS control plane against a frozen ACTIVE-member voter snapshot. This is separate from the local advisory journal below. The server stores the proposal title and its SHA-256 commitment; no private evidence is uploaded. An APPROVED result records the vote outcome only; it does not automatically change roles, transfer funds or execute a policy.</p>
        <label className="block text-xs text-slate-400" htmlFor="authoritative-proposal-title">Proposal title / exact decision text (max 180 characters)</label>
        <input id="authoritative-proposal-title" value={authoritativeProposalTitle} onChange={(event) => setAuthoritativeProposalTitle(event.target.value)} maxLength={180} placeholder="Describe the exact decision being voted on" className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white" />
        <div className="grid grid-cols-[1fr_auto] items-end gap-2">
          <label className="block text-xs text-slate-400" htmlFor="authoritative-proposal-duration">Voting window
            <select id="authoritative-proposal-duration" value={authoritativeProposalDuration} onChange={(event) => setAuthoritativeProposalDuration(event.target.value)} className="mt-1 min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white">
              {[1, 6, 12, 24, 48, 72, 168, 336, 720].map((hours) => <option key={hours} value={String(hours)}>{hours < 24 ? `${hours} hour${hours === 1 ? '' : 's'}` : `${hours / 24} day${hours === 24 ? '' : 's'}`}</option>)}
            </select>
          </label>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || runtime.authoritativeGovernance.busy} onClick={() => {
            const started = native?.refreshAuthoritativeProposals() === true;
            setLastEvent(started ? 'Refreshing signed control-plane proposals' : 'Could not start proposal refresh');
            refresh();
          }}>Refresh</button>
        </div>
        <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || !runtime.e2eeStatus.configured || !authoritativeProposalTitle.trim() || runtime.authoritativeGovernance.busy} onClick={() => {
          const created = native?.createAuthoritativeProposal(authoritativeProposalTitle.trim(), Number(authoritativeProposalDuration)) === true;
          setLastEvent(created ? 'Signed proposal submission queued' : 'Proposal could not be queued; check group, control-plane configuration and pending operation');
          if (created) setAuthoritativeProposalTitle('');
          refresh();
        }}>Create signed proposal</button>
        <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950 p-3">
          <div className="text-xs font-semibold text-slate-200">Create authoritative arbitration case</div>
          <p className="text-xs leading-relaxed text-slate-400">The control plane freezes an odd panel of 3–21 ACTIVE owner/manager/arbitrator devices, excluding the case-party IDs below. The creating device must itself be on the panel. Panel selection is role-based and deterministic; no external conflict-of-interest registry or binding legal authority is claimed.</p>
          <label className="block text-xs text-slate-400" htmlFor="arbitration-title">Case question / exact decision statement
            <input id="arbitration-title" value={arbitrationTitle} onChange={(event) => setArbitrationTitle(event.target.value)} maxLength={180} placeholder="State the exact issue the panel will decide" className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400" htmlFor="arbitration-parties">Case-party device IDs (comma or newline separated)
            <textarea id="arbitration-parties" value={arbitrationParties} onChange={(event) => setArbitrationParties(event.target.value)} rows={2} placeholder="buyer-device-id, seller-device-id" className="mt-1 w-full rounded-lg border border-slate-700 bg-black px-2 py-2 text-xs font-mono text-white" />
          </label>
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || runtime.authoritativeGovernance.busy || !arbitrationTitle.trim()} onClick={() => {
            const created = native?.createAuthoritativeArbitrationProposal(arbitrationTitle.trim(), Number(authoritativeProposalDuration), arbitrationParties) === true;
            setLastEvent(created ? 'Signed arbitration panel creation queued' : 'Arbitration proposal could not be queued; verify an odd panel of at least three eligible non-party devices exists');
            if (created) { setArbitrationTitle(''); setArbitrationParties(''); }
            refresh();
          }}>Create signed arbitration panel</button>
        </div>
        {!runtime.authoritativeGovernance.available ? (
          <p className="text-xs text-amber-200/80">{runtime.authoritativeGovernance.reason || 'Load proposals after starting the mesh and configuring the HTTPS control plane.'}</p>
        ) : runtime.authoritativeGovernance.proposals.length === 0 ? (
          <p className="text-xs text-slate-400">No authoritative proposals have been recorded for this group.</p>
        ) : (
          <ul className="divide-y divide-slate-800 rounded-lg border border-slate-800 bg-slate-950 px-3">
            {runtime.authoritativeGovernance.proposals.map((row) => {
              const id = row.proposal_id || row.proposalId || '';
              let eligibleCount = 0;
              try { eligibleCount = row.eligible_json ? JSON.parse(row.eligible_json).length : 0; } catch { eligibleCount = 0; }
              const endsAt = Number(row.ends_at || 0);
              const status = row.status || 'UNKNOWN';
              return <li key={id} className="space-y-2 py-3">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <p className="min-w-0 flex-1 text-xs font-medium text-slate-100">{row.title || 'Untitled proposal'}</p>
                  <span className="rounded border border-slate-700 px-2 py-0.5 text-xs text-slate-300">{row.kind || 'GOVERNANCE'} · {status}</span>
                </div>
                <p className="break-all text-xs text-slate-400">ID {id} · SHA-256 {row.payload_hash || 'unavailable'}</p>
                <div className="flex flex-wrap gap-3 text-xs text-slate-400">
                  <span>YES {row.yes_count ?? 0}</span><span>NO {row.no_count ?? 0}</span><span>ABSTAIN {row.abstain_count ?? 0}</span>
                  <span>Snapshot {eligibleCount}</span><span>Quorum {row.quorum_percent ?? '—'}%</span>
                  {endsAt > 0 && <span>Ends {new Date(endsAt * 1000).toLocaleString()}</span>}
                </div>
                {row.my_vote ? <p className="text-xs text-emerald-200">Your immutable vote: {row.my_vote}</p> : status === 'OPEN' && <div className="flex flex-wrap gap-2">
                  {(['YES', 'NO', 'ABSTAIN'] as const).map((choice) => <button key={choice} type="button" className={actionClass} disabled={!runtime.native || runtime.authoritativeGovernance.busy} onClick={() => {
                    const queued = native?.castAuthoritativeVote(id, choice) === true;
                    setLastEvent(queued ? `${choice} vote queued for server verification` : 'Vote could not be queued; it may already be immutable or the proposal may be closed');
                    refresh();
                  }}>{choice}</button>)}
                </div>}
              </li>;
            })}
          </ul>
        )}
        <p className="text-xs leading-relaxed text-amber-200/80">A vote is signed by this device identity and immutable once accepted. The server finalizes only after the frozen voter set has voted or the deadline passes. The result is a server-recorded group decision record, not automatic execution of administrative, financial or legal actions. This path requires the control-plane service to be deployed and reachable; no network check is run automatically.</p>
      </section></div></details>


      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: disputes and arbitration</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <h3 className="text-sm font-semibold text-white">Private dispute evidence, appeals and arbitration rounds</h3>
        <p className="text-xs leading-relaxed text-slate-400">Upload only client-encrypted ciphertext. The control plane verifies the ciphertext digest and limits retrieval to the named case parties and current frozen panel. Appeals are signed by a named party. Round replacement is accepted only after the previous round timed out without quorum and the owner/manager wins the generation check.</p>
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-xs text-slate-400">Case ID
            <input value={disputeCaseId} onChange={(event) => setDisputeCaseId(event.target.value.trim())} maxLength={96} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400">Evidence ID
            <input value={disputeEvidenceId} onChange={(event) => setDisputeEvidenceId(event.target.value.trim())} maxLength={96} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
        </div>
        <label className="block text-xs text-slate-400">Encrypted evidence SHA-256
          <input value={disputeDigest} onChange={(event) => setDisputeDigest(event.target.value.trim().toLowerCase())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
        </label>
        <label className="block text-xs text-slate-400">Pre-encrypted ciphertext (base64url, max 1 MiB decoded)
          <textarea value={disputeCiphertext} onChange={(event) => setDisputeCiphertext(event.target.value.trim())} rows={3} className="mt-1 w-full rounded-lg border border-slate-700 bg-black p-2 font-mono text-xs text-white" placeholder="Paste ciphertext only, not plaintext or a private key" />
        </label>
        <label className="block text-xs text-slate-400">Visible-to case device IDs (comma/newline separated)
          <textarea value={disputeVisibleTo} onChange={(event) => setDisputeVisibleTo(event.target.value)} rows={2} className="mt-1 w-full rounded-lg border border-slate-700 bg-black p-2 font-mono text-xs text-white" />
        </label>
        <div className="flex flex-wrap gap-2">
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || disputeCaseId.length < 8 || disputeEvidenceId.length < 8 || !/^[a-f0-9]{64}$/.test(disputeDigest) || !disputeCiphertext.trim() || !disputeVisibleTo.trim()} onClick={() => {
            try {
              const result = JSON.parse(native?.uploadEncryptedDisputeEvidence(
                disputeCaseId, disputeEvidenceId, disputeDigest, disputeCiphertext, disputeVisibleTo
              ) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Confirm encrypted evidence upload on Android' : 'Evidence upload was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Evidence upload failed'); }
          }}>Upload encrypted evidence</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || disputeCaseId.length < 8 || disputeEvidenceId.length < 8} onClick={() => {
            try {
              const result = JSON.parse(native?.accessEncryptedDisputeEvidence(
                disputeCaseId, disputeEvidenceId, Date.now() + 10 * 60 * 1000
              ) || '{}') as { digest?: string; expiresAt?: number };
              setLastEvent(result.digest ? 'Authorized encrypted evidence retrieved; server did not decrypt it' : 'Evidence is not accessible to this device');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Evidence access denied'); }
          }}>Verify my evidence access</button>
        </div>
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-xs text-slate-400">Appeal ID
            <input value={disputeAppealId} onChange={(event) => setDisputeAppealId(event.target.value.trim())} maxLength={96} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
          <div className="flex items-end">
            <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || disputeCaseId.length < 8 || disputeAppealId.length < 8 || disputeEvidenceId.length < 8 || !/^[a-f0-9]{64}$/.test(disputeDigest)} onClick={() => {
              try {
                const result = JSON.parse(native?.submitSignedDisputeAppeal(
                  disputeCaseId, disputeAppealId, disputeEvidenceId, disputeDigest
                ) || '{}') as { pendingConfirmation?: boolean };
                setLastEvent(result.pendingConfirmation ? 'Confirm the party-signed appeal on Android' : 'Appeal submission was not accepted');
              } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Appeal submission failed'); }
            }}>Submit signed appeal</button>
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || disputeCaseId.length < 8} onClick={() => {
            try {
              const result = JSON.parse(native?.arbitrationRounds(disputeCaseId) || '{}') as { rounds?: typeof arbitrationRounds };
              setArbitrationRounds(Array.isArray(result.rounds) ? result.rounds : []);
              setLastEvent('Loaded persisted arbitration rounds');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Arbitration rounds unavailable'); }
          }}>Refresh arbitration rounds</button>
        </div>
        {arbitrationRounds.map((round) => <div key={round.round} className="rounded-lg border border-slate-800 bg-slate-950 p-2 text-xs text-slate-300">
          Round {round.round} · {round.state} · YES {round.yes} / NO {round.no} · quorum {round.quorum} · missing {round.missing} · generation {round.generation}
        </div>)}
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-xs text-slate-400">Expected case generation
            <input type="number" min="1" value={arbitrationGeneration} onChange={(event) => setArbitrationGeneration(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400">Replacement proposal ID
            <input value={replacementProposalId} onChange={(event) => setReplacementProposalId(event.target.value.trim())} maxLength={96} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
        </div>
        <label className="block text-xs text-slate-400">Replacement panel device IDs
          <textarea value={replacementPanel} onChange={(event) => setReplacementPanel(event.target.value)} rows={2} className="mt-1 w-full rounded-lg border border-slate-700 bg-black p-2 font-mono text-xs text-white" placeholder="Odd number of 3–21 eligible non-party device IDs" />
        </label>
        <label className="block text-xs text-slate-400">New round deadline (Unix seconds)
          <input type="number" min="1" value={replacementDeadline} onChange={(event) => setReplacementDeadline(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-white" />
        </label>
        <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || disputeCaseId.length < 8 || !Number.isSafeInteger(Number(arbitrationGeneration)) || Number(arbitrationGeneration) < 1 || replacementProposalId.length < 8 || !replacementPanel.trim() || !Number.isSafeInteger(Number(replacementDeadline)) || Number(replacementDeadline) <= Math.floor(Date.now() / 1000)} onClick={() => {
          try {
            const result = JSON.parse(native?.replaceTimedOutArbitrationRound(
              disputeCaseId, Number(arbitrationGeneration), replacementProposalId, replacementPanel, Number(replacementDeadline)
            ) || '{}') as { pendingConfirmation?: boolean };
            setLastEvent(result.pendingConfirmation ? 'Confirm replacement of the timed-out arbitration panel on Android' : 'Arbitration replacement was not accepted');
          } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Arbitration replacement failed'); }
        }}>Replace timed-out panel</button>
      </section></div></details>

      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: group manager administration</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-sm font-semibold text-white">Owner-authorized manager lifecycle</h3>
          <span className={`rounded-md border px-2 py-1 text-xs ${managerRegistry.isOwner ? 'border-emerald-500/30 text-emerald-200' : 'border-slate-700 text-slate-400'}`}>{managerRegistry.isOwner ? 'OWNER' : 'READ ONLY'}</span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">Manager suspension and replacement are durable role transitions, not advisory votes. The control plane verifies the owner's device signature, the current manager generation and the candidate's ACTIVE membership before changing the group role. A stale generation is rejected.</p>
        <div className="flex flex-wrap items-center gap-2">
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || managerOperationBusy} onClick={() => {
            try {
              const raw = native?.listGroupManagerRecords() || '';
              const parsed = raw ? JSON.parse(raw) as GroupManagerRegistry : { isOwner: false, managers: [], reason: 'manager registry unavailable' };
              setManagerRegistry({ isOwner: parsed.isOwner === true, ownerDeviceId: parsed.ownerDeviceId, groupId: parsed.groupId, managers: Array.isArray(parsed.managers) ? parsed.managers : [], reason: parsed.reason });
              setLastEvent(parsed.reason || `Loaded ${parsed.managers?.length || 0} manager lifecycle record(s)`);
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Manager registry could not be read'); }
          }}>Refresh manager registry</button>
          {managerRegistry.ownerDeviceId && <span className="break-all text-xs text-slate-400">Owner {managerRegistry.ownerDeviceId}</span>}
        </div>
        {managerRegistry.reason && <p className="text-xs text-amber-200">{managerRegistry.reason}</p>}
        {managerRegistry.managers.length === 0 ? <p className="text-xs text-slate-400">No manager lifecycle records loaded. Refresh while connected to the signed control plane.</p> : (
          <div className="space-y-2">
            {managerRegistry.managers.map((manager) => (
              <div key={manager.managerDeviceId} className="space-y-2 rounded-lg border border-slate-800 bg-slate-950 p-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="min-w-0">
                    <p className="break-all font-mono text-xs text-slate-200">{manager.managerDeviceId}</p>
                    <p className="text-xs text-slate-400">generation {manager.generation} · {manager.state} · membership {manager.membershipState || 'unknown'}</p>
                  </div>
                  {managerRegistry.isOwner && manager.membershipState === 'ACTIVE' && manager.state === 'ACTIVE' && <button type="button" className="rounded border border-amber-500/30 px-2 py-1 text-xs text-amber-200" disabled={managerOperationBusy} onClick={() => {
                    setManagerOperationBusy(true);
                    try {
                      const raw = native?.transitionGroupManager(manager.managerDeviceId, manager.generation, 'SUSPEND', null) || '';
                      const result = raw ? JSON.parse(raw) as { state?: string; reason?: string; ok?: boolean } : {};
                      setLastEvent(result.state === 'SUSPENDED' ? 'Owner-signed manager suspension committed' : (result.reason || 'Manager suspension failed'));
                      const registryRaw = native?.listGroupManagerRecords() || '';
                      if (registryRaw) setManagerRegistry(JSON.parse(registryRaw) as GroupManagerRegistry);
                    } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Manager suspension failed'); }
                    finally { setManagerOperationBusy(false); }
                  }}>Suspend</button>}
                </div>
                {managerRegistry.isOwner && manager.membershipState === 'ACTIVE' && manager.state === 'SUSPENDED' && (
                  <div className="flex flex-col gap-2 border-t border-slate-800 pt-2">
                    <input value={managerReplacementId} onChange={(event) => setManagerReplacementId(event.target.value.replace(/[^A-Za-z0-9_-]/g, '').slice(0, 64))} placeholder="ACTIVE member device ID" className="min-h-10 w-full rounded-lg border border-slate-700 bg-slate-900 px-2 text-xs font-mono text-white" />
                    <button type="button" className={primaryClass} disabled={managerOperationBusy || managerReplacementId.length < 16 || managerReplacementId === manager.managerDeviceId} onClick={() => {
                      setManagerOperationBusy(true);
                      try {
                        const raw = native?.transitionGroupManager(manager.managerDeviceId, manager.generation, 'REPLACE', managerReplacementId) || '';
                        const result = raw ? JSON.parse(raw) as { state?: string; managerDeviceId?: string; reason?: string } : {};
                        setLastEvent(result.state === 'ACTIVE' ? `Manager replaced by ${result.managerDeviceId}` : (result.reason || 'Manager replacement failed'));
                        if (result.state === 'ACTIVE') setManagerReplacementId('');
                        const registryRaw = native?.listGroupManagerRecords() || '';
                        if (registryRaw) setManagerRegistry(JSON.parse(registryRaw) as GroupManagerRegistry);
                      } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Manager replacement failed'); }
                      finally { setManagerOperationBusy(false); }
                    }}>Replace with ACTIVE member</button>
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </section></div></details>

      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Manage members and device roles</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-sm font-semibold text-white">Owner-approved group devices and roles</h3>
          <span className={`rounded-md border px-2 py-1 text-xs ${memberRegistry.isOwner ? 'border-emerald-500/30 text-emerald-200' : 'border-slate-700 text-slate-400'}`}>{memberRegistry.isOwner ? 'OWNER' : 'READ ONLY'}</span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">This is the authoritative group membership list. Adding a device requires it to be operator-enrolled first and then explicitly approved by the group owner with this device's signed request. Removing a member revokes only this group's membership, not the device's global enrollment. Assigning an arbitrator role makes the device eligible for selection into a frozen arbitration panel; it does not prove independence or absence of conflicts.</p>
        <div className="flex flex-wrap items-center gap-2">
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || memberOperationBusy} onClick={() => {
            try {
              const raw = native?.listAuthoritativeGroupMembers() || '';
              const parsed = raw ? JSON.parse(raw) as AuthoritativeGroupMemberRegistry : { available: false, isOwner: false, members: [], reason: 'member registry unavailable' };
              setMemberRegistry({ available: parsed.available === true, isOwner: parsed.isOwner === true, ownerDeviceId: parsed.ownerDeviceId, groupId: parsed.groupId, reason: parsed.reason, members: Array.isArray(parsed.members) ? parsed.members : [] });
              setLastEvent(parsed.reason || `Loaded ${parsed.members?.length || 0} authoritative group member(s)`);
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Group member registry could not be read'); }
          }}>Refresh signed roster</button>
          {memberRegistry.ownerDeviceId && <span className="break-all text-xs text-slate-400">Owner {memberRegistry.ownerDeviceId}</span>}
        </div>
        {memberRegistry.reason && <p className="text-xs text-amber-200">{memberRegistry.reason}</p>}
        {memberRegistry.isOwner && <div className="grid gap-2 rounded-lg border border-slate-800 bg-slate-950 p-2">
          <label className="block text-xs text-slate-400" htmlFor="member-device-id">Already-enrolled device ID
            <input id="member-device-id" value={memberDeviceIdInput} onChange={(event) => setMemberDeviceIdInput(event.target.value.replace(/[^A-Za-z0-9_-]/g, '').slice(0, 64))} minLength={16} maxLength={64} placeholder="P-256 device fingerprint" className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs font-mono text-white" />
          </label>
          <div className="flex flex-wrap gap-2">
            <select aria-label="New member role" value={memberRoleInput} onChange={(event) => setMemberRoleInput(event.target.value as 'member' | 'manager' | 'arbitrator')} className="min-h-10 flex-1 rounded-lg border border-slate-700 bg-slate-900 px-2 text-xs text-white">
              <option value="member">Member</option><option value="manager">Manager</option><option value="arbitrator">Arbitrator</option>
            </select>
            <button type="button" className={primaryClass} disabled={memberOperationBusy || memberDeviceIdInput.length < 16} onClick={() => {
              setMemberOperationBusy(true);
              try {
                const raw = native?.addAuthoritativeGroupMember(memberDeviceIdInput, memberRoleInput) || '';
                const result = raw ? JSON.parse(raw) as { state?: string; role?: string; reason?: string } : {};
                setLastEvent(result.state === 'ACTIVE' ? `Owner approved device as ${result.role}` : (result.reason || 'Member approval failed'));
                const registryRaw = native?.listAuthoritativeGroupMembers() || '';
                if (registryRaw) setMemberRegistry(JSON.parse(registryRaw) as AuthoritativeGroupMemberRegistry);
                if (result.state === 'ACTIVE') setMemberDeviceIdInput('');
              } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Member approval failed'); }
              finally { setMemberOperationBusy(false); }
            }}>Approve device</button>
          </div>
        </div>}
        {memberRegistry.members.length > 0 ? <div className="space-y-2">
          {memberRegistry.members.map((member) => <div key={member.deviceId} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-slate-800 bg-slate-950 p-2">
            <div className="min-w-0 flex-1"><p className="break-all font-mono text-xs text-slate-200">{member.deviceId}</p><p className="text-xs text-slate-400">{member.role} · joined {new Date(member.joinedAt * 1000).toLocaleDateString()} · event barrier {member.joinedAfterSeq}</p></div>
            {memberRegistry.isOwner && member.role !== 'owner' && <button type="button" className="rounded border border-rose-500/30 px-2 py-1 text-xs text-rose-200" disabled={memberOperationBusy} onClick={() => {
              setMemberOperationBusy(true);
              try {
                const raw = native?.revokeAuthoritativeGroupMember(member.deviceId) || '';
                const result = raw ? JSON.parse(raw) as { state?: string; reason?: string } : {};
                setLastEvent(result.state === 'REVOKED' ? `Group membership revoked for ${member.deviceId}` : (result.reason || 'Member revocation failed'));
                const registryRaw = native?.listAuthoritativeGroupMembers() || '';
                if (registryRaw) setMemberRegistry(JSON.parse(registryRaw) as AuthoritativeGroupMemberRegistry);
              } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Member revocation failed'); }
              finally { setMemberOperationBusy(false); }
            }}>Revoke group access</button>}
          </div>)}
        </div> : <p className="text-xs text-slate-400">Refresh the signed roster to see current group membership.</p>}
      </section></div></details>


      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: device identity, recovery and revocation</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-sm font-semibold text-white">Root-device identity, recovery and global revocation</h3>
          <span className="text-xs text-slate-400">{ownedDevices.length} linked device(s)</span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">Each enrolled device is initially its own root. The root owner can sign links for at most nine additional devices (ten total), create a one-time 24-hour recovery code and globally revoke a linked device. Recovery registers a new key but never exports/restores the old Android Keystore key or automatically restores group membership. Sensitive actions require a native Android confirmation.</p>
        <div className="grid grid-cols-2 gap-2">
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const raw = native?.listOwnedDevices() || '';
              const parsed = raw ? JSON.parse(raw) as { devices?: typeof ownedDevices } : {};
              setOwnedDevices(Array.isArray(parsed.devices) ? parsed.devices : []);
              setLastEvent('Loaded root-linked devices');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Owned-device registry unavailable'); }
          }}>Refresh owned devices</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const raw = native?.sybilReadiness() || '';
              const parsed = raw ? JSON.parse(raw) : {};
              setSybilReadiness(parsed);
              setLastEvent(parsed.available ? 'Loaded server root-identity / Sybil readiness' : (parsed.reason || 'Sybil readiness unavailable'));
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Sybil readiness unavailable'); }
          }}>Check Sybil limits</button>
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const result = JSON.parse(native?.createDeviceRecoveryCode() || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Confirm on Android to create and display the one-time recovery code' : 'Recovery code request was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Recovery code creation failed'); }
          }}>Create one-time recovery code</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const raw = native?.pendingDeviceRevocations() || '';
              const parsed = raw ? JSON.parse(raw) as { events?: typeof pendingRevocations } : {};
              setPendingRevocations(Array.isArray(parsed.events) ? parsed.events.filter((event) => event.signatureVerified) : []);
              setLastEvent('Loaded locally verified pending revocation notices');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Revocation inbox unavailable'); }
          }}>Refresh verified revocation inbox</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const raw = native?.ownedDeviceRevocations() || '';
              const parsed = raw ? JSON.parse(raw) as { available?: boolean; events?: typeof ownedRevocationStatuses; reason?: string } : {};
              setOwnedRevocationStatuses(Array.isArray(parsed.events) ? parsed.events : []);
              setLastEvent(parsed.available === false ? (parsed.reason || 'Owner revocation status unavailable') : 'Loaded owner-visible per-device revocation ACK status');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Owner revocation status unavailable'); }
          }}>Refresh global revocation status</button>
        </div>
        <div className="grid gap-2 rounded-lg border border-slate-800 bg-slate-950 p-3">
          <div className="text-xs font-semibold text-slate-200">Link another already-enrolled device</div>
          <label className="block text-xs text-slate-400">Device ID
            <input value={linkedDeviceId} onChange={(event) => setLinkedDeviceId(event.target.value.trim())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" placeholder="Enrolled P-256 device ID" />
          </label>
          <label className="block text-xs text-slate-400">Enrolled public-key SHA-256 fingerprint
            <input value={linkedDeviceFingerprint} onChange={(event) => setLinkedDeviceFingerprint(event.target.value.trim().toLowerCase())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" placeholder="64 lowercase hexadecimal characters" />
          </label>
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || linkedDeviceId.length < 16 || !/^[a-f0-9]{64}$/.test(linkedDeviceFingerprint)} onClick={() => {
            try {
              const result = JSON.parse(native?.approveOwnedDevice(linkedDeviceId, linkedDeviceFingerprint) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Review the device ID and fingerprint in the native confirmation dialog' : 'Device link request was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Device linking failed'); }
          }}>Owner-sign device link</button>
        </div>
        <div className="grid gap-2 rounded-lg border border-slate-800 bg-slate-950 p-3">
          <div className="text-xs font-semibold text-slate-200">Redeem a recovery code on this new device</div>
          <label className="block text-xs text-slate-400">Recovery ID
            <input value={recoveryIdInput} onChange={(event) => setRecoveryIdInput(event.target.value.trim())} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400">One-time code
            <input value={recoveryCodeInput} onChange={(event) => setRecoveryCodeInput(event.target.value.trim())} type="password" autoCapitalize="none" className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
          <button type="button" className={actionClass} disabled={!runtime.native || !e2eeControlPlaneUrl.trim() || recoveryIdInput.length < 16 || recoveryCodeInput.length < 32} onClick={() => {
            try {
              const result = JSON.parse(native?.redeemDeviceRecoveryCode(e2eeControlPlaneUrl.trim(), recoveryIdInput, recoveryCodeInput) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Confirm recovery redemption on Android' : 'Recovery redemption was not accepted');
              setRecoveryCodeInput('');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Recovery redemption failed'); }
          }}>Redeem on this device</button>
        </div>
        {sybilReadiness.available && <p className={`text-xs ${sybilReadiness.eligible ? 'text-emerald-300' : 'text-amber-200'}`}>{sybilReadiness.identityCount} root identity/identities · {sybilReadiness.deviceCount} active device(s) · limit {sybilReadiness.maxDevicesPerOwner} per root{sybilReadiness.eligible ? ' · within configured limit' : ' · registry requires attention'}</p>}
        {sybilReadiness.reason && !sybilReadiness.available && <p className="text-xs text-amber-200">{sybilReadiness.reason}</p>}
        {ownedDevices.map((device) => <div key={device.deviceId} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-slate-800 bg-slate-950 p-2">
          <div className="min-w-0 flex-1"><div className="break-all font-mono text-xs text-slate-200">{device.deviceId}</div><div className="break-all font-mono text-xs text-slate-400">{device.fingerprint} · generation {device.generation} · {device.source}</div></div>
          <button type="button" className="rounded border border-rose-500/30 px-2 py-1 text-xs text-rose-200" onClick={() => {
            try {
              const result = JSON.parse(native?.revokeOwnedDevice(device.deviceId) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Review the global revocation effect in the native confirmation dialog' : 'Revocation request was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Global device revocation failed'); }
          }}>Globally revoke</button>
        </div>)}
        {pendingRevocations.map((event) => <div key={event.eventId} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-500/20 bg-slate-950 p-2">
          <div className="min-w-0 flex-1"><div className="break-all font-mono text-xs text-slate-200">{event.deviceId}</div><div className="text-xs text-emerald-300">Owner signature verified · generation {event.generation}</div></div>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const result = JSON.parse(native?.acknowledgeDeviceRevocation(event.eventId) || '{}') as { acknowledged?: boolean; reason?: string };
              setLastEvent(result.acknowledged === true
                ? 'Acknowledged verified revocation event'
                : (result.reason || 'Revocation acknowledgement was not confirmed'));
              if (result.acknowledged === true) refresh();
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Revocation acknowledgement failed'); }
          }}>ACK verified event</button>
        </div>)}
        {ownedRevocationStatuses.length > 0 && <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950 p-3">
          <div className="text-xs font-semibold text-slate-200">Global device revocation receipts</div>
          <p className="text-xs leading-relaxed text-slate-400">ACK means that the recipient device acknowledged a locally verified owner-signed revocation notice. PENDING means no ACK is recorded; it does not prove that the device is offline.</p>
          {ownedRevocationStatuses.map((event) => <div key={event.eventId} className="space-y-2 rounded-lg border border-slate-800 p-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="min-w-0 flex-1"><div className="break-all font-mono text-xs text-slate-200">{event.deviceId}</div><div className="text-xs text-slate-400">Generation {event.generation} · {event.acknowledgedCount}/{event.requiredRecipientCount} ACKs</div></div>
              <span className={event.state === 'COMPLETE' ? 'rounded border border-emerald-500/30 px-2 py-1 text-xs text-emerald-200' : event.state === 'NO_RECIPIENTS' ? 'rounded border border-slate-700 px-2 py-1 text-xs text-slate-300' : 'rounded border border-amber-500/30 px-2 py-1 text-xs text-amber-200'}>{event.state}</span>
            </div>
            {event.state === 'NO_RECIPIENTS' ? <p className="text-xs text-slate-400">No active peer devices were in the required recipient snapshot; no peer ACK was expected.</p> : <div className="space-y-1">
              {event.recipients.map((recipient) => <div key={recipient.deviceId} className="flex flex-wrap items-center justify-between gap-2 text-xs">
                <span className="break-all font-mono text-slate-400">{recipient.deviceId}</span>
                <span className={recipient.acknowledged ? 'text-emerald-300' : 'text-amber-200'}>{recipient.status}{recipient.acknowledgedAt ? ' · ' + new Date(recipient.acknowledgedAt * 1000).toLocaleString() : ''}</span>
              </div>)}
            </div>}
          </div>)}
        </div>}
      </section></div></details>


      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: restricted Internet gateway</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-sm font-semibold text-white">Restricted Internet gateway</h3>
          <span className={`rounded-md border px-2 py-1 text-xs ${runtime.internetGatewayStatus.enabled ? 'border-emerald-500/30 text-emerald-200' : 'border-slate-700 text-slate-400'}`}>{runtime.internetGatewayStatus.enabled ? 'GROUP ENABLED' : 'GROUP OFF'}</span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">Manage the optional operator-hosted HTTP CONNECT proxy. It permits TCP 80/443 only and enforces a group daily byte quota. This is not a full IP/UDP VPN and does not automatically route the Android tunnel through the proxy. The group owner controls quota; the operator must separately deploy and enable the gateway service. A policy change revokes unclaimed session tokens; an already claimed session drains only its reserved byte cap. A lower quota is rejected if it would undercut today's committed usage plus outstanding reservations.</p>
        <label className="block text-xs text-slate-400" htmlFor="gateway-quota">Daily group quota (MiB)
          <input id="gateway-quota" type="number" min="1" max="953674" step="1" value={gatewayQuotaMb} onChange={(event) => setGatewayQuotaMb(event.target.value)} className="mt-1 min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white" />
        </label>
        <div className="grid grid-cols-2 gap-2">
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || runtime.internetGatewayStatus.busy || !Number.isSafeInteger(Number(gatewayQuotaMb)) || Number(gatewayQuotaMb) < 1 || Number(gatewayQuotaMb) > 953674} onClick={() => {
            const bytes = Math.floor(Number(gatewayQuotaMb) * 1048576);
            const queued = native?.configureInternetGateway(true, bytes) === true;
            setLastEvent(queued ? 'Owner-authorized gateway quota update queued' : 'Gateway configuration could not be queued');
            refresh();
          }}>Enable / update quota</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || runtime.internetGatewayStatus.busy} onClick={() => {
            const queued = native?.configureInternetGateway(false, 0) === true;
            setLastEvent(queued ? 'Gateway disable request queued' : 'Gateway disable request could not be queued');
            refresh();
          }}>Disable group gateway</button>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="text-xs text-slate-400">{runtime.internetGatewayStatus.reason || (runtime.internetGatewayStatus.available ? `Quota ${(runtime.internetGatewayStatus.dailyQuotaBytes || 0) / 1048576} MiB · today committed ${((runtime.internetGatewayStatus.committedBytes || 0) / 1048576).toFixed(1)} MiB · reserved ${((runtime.internetGatewayStatus.reservedBytes || 0) / 1048576).toFixed(1)} MiB · revoked unclaimed tokens ${runtime.internetGatewayStatus.revokedUnclaimedSessions || 0}` : 'No control-plane configuration loaded')}</p>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || !runtime.internetGatewayStatus.enabled || runtime.internetGatewayStatus.busy} onClick={() => {
            setShowGatewayToken(false);
            const queued = native?.requestInternetGatewayCredentials() === true;
            setLastEvent(queued ? 'Single-use gateway session request queued' : 'Gateway session request could not be queued');
            refresh();
          }}>Request one-use session</button>
        </div>
        {runtime.internetGatewayStatus.proxy && runtime.internetGatewayStatus.token && !runtime.internetGatewayStatus.credentialsExpired && (runtime.internetGatewayStatus.expiresAt || 0) * 1000 > Date.now() ? (
          <div className="space-y-2 rounded-lg border border-amber-500/25 bg-slate-950 p-3">
            <div className="text-xs font-semibold uppercase tracking-wide text-amber-200">Temporary bearer credential · do not share</div>
            <div className="text-xs text-slate-300">Proxy: <span className="font-mono text-cyan-200">{runtime.internetGatewayStatus.proxy}</span></div>
            <label className="block text-xs text-slate-400" htmlFor="gateway-bearer-token">Single-use token
              <input id="gateway-bearer-token" readOnly type={showGatewayToken ? 'text' : 'password'} value={runtime.internetGatewayStatus.token} onFocus={(event) => event.currentTarget.select()} className="mt-1 min-h-11 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-slate-100" />
            </label>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <button type="button" className={actionClass} onClick={() => setShowGatewayToken((value) => !value)}>{showGatewayToken ? 'Hide token' : 'Reveal token'}</button>
              <span className="text-xs text-slate-400">Expires {new Date((runtime.internetGatewayStatus.expiresAt || 0) * 1000).toLocaleTimeString()}</span>
            </div>
            <p className="text-xs leading-relaxed text-slate-400">{runtime.internetGatewayStatus.protocol} · session cap {((runtime.internetGatewayStatus.maxBytes || 0) / 1048576).toFixed(1)} MiB. Use as the HTTP Proxy-Authorization: Bearer credential in a compatible client. It is not stored in persistent preferences and is removed from runtime status after expiry.</p>
          </div>
        ) : null}
        <p className="text-xs leading-relaxed text-amber-200/80">The quota controls and session credentials require a reachable HTTPS control plane. Enabling the group setting does not deploy the operator gateway. Do not expose a plaintext proxy to a public interface.</p>
      </section></div></details>


      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: relay offers and gateway capacity</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-cyan-500/25 bg-[#0A0B0D] p-3">
        <h3 className="text-sm font-semibold text-white">Signed relay offers and multi-gateway capacity</h3>
        <p className="text-xs leading-relaxed text-slate-400">Provider offers require explicit native consent and can be withdrawn. Capacity leases are owner/manager signed and allocations are reserved atomically with exact byte conservation. This allocates the control-plane schedule only: no multi-gateway data-plane workers are deployed by this operation.</p>
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-xs text-slate-400">Offer cap (MiB)
            <input type="number" min="1" value={relayMaxMiB} onChange={(event) => setRelayMaxMiB(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-slate-950 px-2 text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400">Legal notice version
            <input value={relayPolicyVersion} onChange={(event) => setRelayPolicyVersion(event.target.value)} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-slate-950 px-2 text-xs text-white" />
          </label>
        </div>
        <div className="flex flex-wrap gap-2">
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || !Number.isFinite(Number(relayMaxMiB)) || Number(relayMaxMiB) <= 0 || !relayPolicyVersion.trim()} onClick={() => {
            try {
              const result = JSON.parse(native?.createSignedRelayOffer(Math.floor(Number(relayMaxMiB) * 1048576), relayPolicyVersion.trim()) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Review and confirm signed relay consent on Android' : 'Relay offer request was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Relay offer creation failed'); }
          }}>Sign and publish offer</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const result = JSON.parse(native?.listRelayOffers() || '{}') as { offers?: typeof relayOffers };
              setRelayOffers(Array.isArray(result.offers) ? result.offers : []);
              setLastEvent('Loaded active signed relay offers');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Relay offers unavailable'); }
          }}>Refresh offers</button>
        </div>
        {relayOffers.map((offer) => <div key={offer.offerId} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-slate-800 bg-slate-950 p-2">
          <div className="min-w-0 flex-1"><div className="break-all font-mono text-xs text-slate-200">{offer.offerId}</div><div className="text-xs text-slate-400">{offer.providerDeviceId} · {(offer.maxBytes / 1048576).toFixed(1)} MiB · expires {new Date(offer.expiresAt).toLocaleTimeString()}</div></div>
          <button type="button" className="rounded border border-rose-500/30 px-2 py-1 text-xs text-rose-200" onClick={() => {
            try {
              const result = JSON.parse(native?.withdrawSignedRelayOffer(offer.offerId) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Confirm relay consent withdrawal on Android' : 'Withdrawal request was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Relay withdrawal failed'); }
          }}>Withdraw</button>
        </div>)}
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-xs text-slate-400">Gateway capacity (MiB)
            <input type="number" min="1" value={gatewayCapacityMiB} onChange={(event) => setGatewayCapacityMiB(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-slate-950 px-2 text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400">Transfer ID
            <input value={gatewayTransferId} onChange={(event) => setGatewayTransferId(event.target.value.trim())} maxLength={96} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-slate-950 px-2 font-mono text-xs text-white" />
          </label>
        </div>
        <div className="flex flex-wrap gap-2">
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || !Number.isFinite(Number(gatewayCapacityMiB)) || Number(gatewayCapacityMiB) <= 0} onClick={() => {
            try {
              const result = JSON.parse(native?.publishSignedGatewayCapacity(Math.floor(Number(gatewayCapacityMiB) * 1048576)) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Confirm signed ten-minute gateway capacity lease on Android' : 'Capacity lease request was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Gateway capacity publish failed'); }
          }}>Publish signed capacity</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            try {
              const result = JSON.parse(native?.listGatewayCapacities() || '{}') as { capacities?: typeof gatewayCapacities };
              setGatewayCapacities(Array.isArray(result.capacities) ? result.capacities : []);
              setLastEvent('Loaded current signed gateway capacity leases');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Gateway capacities unavailable'); }
          }}>Refresh capacity pool</button>
        </div>
        {gatewayCapacities.map((capacity) => <div key={capacity.gatewayId} className="break-all rounded-lg border border-slate-800 bg-slate-950 p-2 text-xs text-slate-400">
          <div className="font-mono text-slate-200">{capacity.gatewayId}</div>
          {(capacity.assignedBytes / 1048576).toFixed(1)} / {(capacity.quotaBytes / 1048576).toFixed(1)} MiB reserved · lease expires {new Date(capacity.expiresAt).toLocaleTimeString()}
        </div>)}
        <label className="block text-xs text-slate-400">Total transfer reservation (MiB)
          <input type="number" min="0.01" step="0.01" value={gatewayTransferMiB} onChange={(event) => setGatewayTransferMiB(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-slate-950 px-2 text-xs text-white" />
        </label>
        <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || gatewayTransferId.length < 8 || !Number.isFinite(Number(gatewayTransferMiB)) || Number(gatewayTransferMiB) <= 0} onClick={() => {
          try {
            const result = JSON.parse(native?.allocateSignedGatewayCapacity(gatewayTransferId, Math.floor(Number(gatewayTransferMiB) * 1048576)) || '{}') as { pendingConfirmation?: boolean };
            setLastEvent(result.pendingConfirmation ? 'Confirm atomically reserved gateway capacity on Android' : 'Gateway allocation request was not accepted');
          } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Gateway allocation failed'); }
        }}>Reserve transfer across gateways</button>
      </section></div></details>

      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: local governance tallies</summary><div className="mt-2 space-y-3"><section className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <h3 className="text-sm font-semibold text-white">Local proposal tallies</h3>
        <p className="text-xs leading-relaxed text-slate-400">Tallies use the locally observed ACTIVE roster and latest signed vote from each active device. They are advisory only, not owner-authoritative consensus.</p>
        {!runtime.groupPolicyTally.available ? <p className="text-xs text-slate-400">Tally unavailable: {runtime.groupPolicyTally.reason || 'unknown error'}</p> : runtime.groupPolicyTally.proposals.length === 0 ? <p className="text-xs text-slate-400">No proposals have been recorded.</p> : (
          <ul className="divide-y divide-slate-800 rounded-lg border border-slate-800 bg-slate-950 px-3">
            {runtime.groupPolicyTally.proposals.map((row) => <li key={row.proposalId} className="space-y-1 py-3">
              <p className="text-xs text-slate-200">{row.proposal}</p>
              <div className="flex flex-wrap gap-3 text-xs text-slate-400"><span>YES {row.yes}</span><span>NO {row.no}</span><span>ABSTAIN {row.abstain}</span><span>Eligible {row.eligible}</span></div>
              <p className={`text-xs ${row.localQuorumPassed ? 'text-emerald-300' : row.rosterComplete ? 'text-amber-200' : 'text-rose-300'}`}>{row.localQuorumPassed ? 'Local quorum threshold met · not binding' : row.rosterComplete ? 'Local quorum not met' : 'Roster incomplete/conflicted · no decision'}</p>
            </li>)}
          </ul>
        )}
      </section></div></details>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: policy and reputation status</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <h3 className="text-sm font-semibold text-white">Connected policy feature projections</h3>
        {!runtime.groupPolicyFeatures.available ? (
          <p className="text-xs text-slate-400">Feature projections unavailable: {runtime.groupPolicyFeatures.reason || 'unknown error'}</p>
        ) : (
          <>
            <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
              {[
                ['Verified journal events', runtime.groupPolicyFeatures.verifiedJournalEntries ?? 0],
                ['Reports', runtime.groupPolicyFeatures.reportCount ?? 0],
                ['Endorsements', runtime.groupPolicyFeatures.endorsementCount ?? 0],
                ['Reputation signals', runtime.groupPolicyFeatures.reputationSignalCount ?? 0],
              ].map(([label, count]) => <div key={label} className="rounded-lg border border-slate-800 bg-slate-950 p-2"><div className="text-xs text-slate-400">{label}</div><div className="mt-1 text-lg font-semibold text-slate-100">{count}</div></div>)}
            </div>
            <div className="space-y-1 text-xs text-slate-400">
              <p>Active local members: {runtime.groupPolicyFeatures.activeMemberCount ?? 0} · locally tenure-eligible: {runtime.groupPolicyFeatures.locallyTenureEligibleCount ?? 0} · roster complete: {runtime.groupPolicyFeatures.rosterComplete ? 'yes' : 'no'}</p>
              <p>Scores are calculated per member and include only independently verified evidence. A valid device signature alone never verifies an allegation.</p>
              <p className="text-amber-200/80">{runtime.groupPolicyFeatures.authorityNote || 'Advisory local projections only; no binding roles, financial or arbitration outcome.'}</p>
            </div>
            {(runtime.groupPolicyFeatures.reports?.length ?? 0) > 0 && (
              <div className="space-y-1"><div className="text-xs font-semibold text-slate-200">Recent reports</div>
                {runtime.groupPolicyFeatures.reports?.slice(-5).reverse().map((row) => <div key={row.reportId} className="rounded-lg border border-slate-800 bg-slate-950 p-2 text-xs text-slate-400"><div className="flex justify-between gap-2"><span className="font-semibold text-amber-200">{row.state}</span><span>{row.appealCount} appeal signal(s)</span></div><div className="mt-1 break-all">{row.reporterId} → {row.subjectId}</div><div className="mt-1 break-all font-mono">Evidence SHA-256: {row.evidenceDigest}</div></div>)}
              </div>
            )}
            {(runtime.groupPolicyFeatures.endorsements?.length ?? 0) > 0 && (
              <div className="space-y-1"><div className="text-xs font-semibold text-slate-200">Recent endorsements</div>
                {runtime.groupPolicyFeatures.endorsements?.slice(-5).reverse().map((row) => <div key={`${row.subjectId}:${row.endorserId}:${row.evidenceDigest}`} className="rounded-lg border border-slate-800 bg-slate-950 p-2 text-xs text-slate-400"><div className="break-all">{row.endorserId} → {row.subjectId}</div><div className="mt-1 break-all font-mono">Evidence SHA-256: {row.evidenceDigest}</div></div>)}
              </div>
            )}
            {(runtime.groupPolicyFeatures.reputationScores?.length ?? 0) > 0 && (
              <div className="space-y-1"><div className="text-xs font-semibold text-slate-200">Per-member verified reputation</div>
                {runtime.groupPolicyFeatures.reputationScores?.slice(0, 10).map((row) => <div key={row.subjectId} className="flex items-center justify-between gap-2 rounded-lg border border-slate-800 bg-slate-950 p-2 text-xs text-slate-400"><span className="break-all font-mono">{row.subjectId}</span><span className="shrink-0">{row.score} · {row.independentlyVerifiedSignalCount} verified</span></div>)}
              </div>
            )}
            {(runtime.groupPolicyFeatures.arbitrationTallies?.length ?? 0) > 0 && (
              <div className="space-y-1"><div className="text-xs font-semibold text-slate-200">Advisory arbitration votes</div>
                {runtime.groupPolicyFeatures.arbitrationTallies?.slice(-5).map((row) => <div key={row.caseId} className="rounded-lg border border-slate-800 bg-slate-950 p-2 text-xs text-slate-400"><div className="break-all font-mono">{row.caseId}</div><div>YES {row.yes} · NO {row.no} · ABSTAIN {row.abstain} · voters {row.voters}</div><div className="text-amber-200">No binding decision · trusted arbitrator roster not configured</div></div>)}
              </div>
            )}
          </>
        )}
      </section></div></details>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: signed group record history</summary><div className="mt-2 space-y-3"><section className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2"><h3 className="text-sm font-semibold text-white">Recent signed records</h3><span className="text-xs text-slate-400">{runtime.groupPolicyJournalStatus.rows.length} shown</span></div>
        {!runtime.groupPolicyJournalStatus.available ? <p className="text-xs text-amber-200">Journal unavailable: {runtime.groupPolicyJournalStatus.reason || 'unknown error'}</p> : runtime.groupPolicyJournalStatus.rows.length === 0 ? <p className="text-xs text-slate-400">No signed group policy records have been stored on this device.</p> : (
          <ul className="divide-y divide-slate-800 rounded-lg border border-slate-800 bg-slate-950 px-3">
            {runtime.groupPolicyJournalStatus.rows.map((row) => <li key={row.commandId} className="space-y-1 py-3">
              <div className="flex items-center justify-between gap-2"><span className="text-xs font-semibold text-cyan-200">{row.kind.replaceAll('_',' ')}</span><button type="button" className="text-xs text-sky-300 underline" disabled={!runtime.native || !runtime.running} onClick={() => {
                const retried = native?.retryGroupPolicyCommand(row.commandId) === true;
                setLastEvent(retried ? 'Signed group policy command rebroadcast' : 'Could not rebroadcast this group policy command');
              }}>Rebroadcast</button></div>
              <div className="break-all font-mono text-xs text-slate-400">{row.commandId} · {row.actorId}</div>
              {row.targetId && <div className="break-all text-xs text-slate-400">Target: {row.targetId}</div>}
              <p className="break-words text-xs text-slate-300">{row.payload}</p>
              <div className="text-xs text-slate-400">{new Date(row.createdAt).toLocaleString()}</div>
            </li>)}
          </ul>
        )}
      </section></div></details>
      </div>

<div hidden={activeTab !== 'messages'}>
      <div className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Activity className="h-4 w-4 text-cyan-400" /> Encrypted messaging</div>
        <textarea value={message} onChange={(event) => setMessage(event.target.value)} rows={2} maxLength={120}
          placeholder="Message (up to 120 UTF-8 bytes)"
          className="w-full resize-y rounded-lg border border-slate-700 bg-slate-950 p-3 text-sm text-white outline-none focus:border-cyan-400" />
        <div className="grid grid-cols-2 items-end gap-2">
          <label className="block text-xs text-slate-400">Message expiry
            <select value={messageExpirySeconds} onChange={(event) => setMessageExpirySeconds(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-slate-950 px-2 text-xs text-white" disabled={!runtime.e2eeStatus.enabled}>
              <option value="0">Never</option><option value="3600">1 hour</option><option value="86400">24 hours</option><option value="604800">7 days</option><option value="2592000">30 days</option>
            </select>
          </label>
          <div className="flex flex-col items-end gap-2 text-xs text-slate-400">
            <span>{new TextEncoder().encode(message).length}/120 bytes</span>
            <button className={primaryClass} disabled={!canSend} onClick={() => {
            if (runtime.e2eeStatus.enabled) {
              const messageId = native?.sendE2eeGroupMessage(message.trim(), Number(messageExpirySeconds)) || '';
              setLastEvent(messageId ? `E2EE message ${messageId} queued; author edit/delete is available after relay acceptance` : 'E2EE message was not accepted');
              if (messageId) { setMessage(''); refresh(); }
            } else {
              const accepted = native?.sendMessage(message.trim()) === true;
              setLastEvent(accepted ? 'Message accepted into the encrypted outbox' : 'Message was not accepted; check mesh state and message size');
              if (accepted) setMessage('');
            }
          }}>Queue encrypted message</button>
        </div>
      </div>
      <section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-sm font-semibold text-white">Received encrypted messages</h3>
          <span className="rounded-full border border-slate-700 px-2 py-1 text-xs text-slate-300">{runtime.e2eeInbox.length} unread / unacknowledged</span>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">Messages and control events decrypted on this device appear here. Acknowledging an item records that this device has processed it; it does not mean every group member has received it.</p>
        {runtime.e2eeInbox.length === 0 ? (
          <p className="rounded-lg border border-dashed border-slate-700 bg-slate-950 p-3 text-center text-xs text-slate-400">No decrypted messages are waiting on this device.</p>
        ) : (
          <div className="space-y-2">
            {runtime.e2eeInbox.map((item) => (
              <div key={item.sequence} className="rounded-lg border border-slate-800 bg-slate-950 p-3">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0 flex-1">
                    <div className="text-xs text-cyan-200">{item.type} · {item.senderDeviceId?.slice(0, 12) || 'group event'} · #{item.sequence}</div>
                    <p className="mt-1 whitespace-pre-wrap break-words text-sm text-slate-100">{item.plaintext || 'Encrypted group control event'}</p>
                  </div>
                  <button type="button" className="shrink-0 rounded-lg border border-slate-700 px-2 py-1 text-xs text-slate-300" onClick={() => {
                    const acknowledged = native?.acknowledgeE2eeInboxEvent(item.sequence) === true;
                    setLastEvent(acknowledged ? 'Message acknowledged on this device' : 'Could not acknowledge this message');
                    if (acknowledged) refresh();
                  }}>Acknowledge</button>
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {runtime.e2eeStatus.enabled && runtime.e2eeOwnedMessages.length > 0 && (
        <section className="mt-2 space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
          <div className="text-xs font-semibold text-white">Your E2EE messages · author controls</div>
          <p className="text-xs text-slate-400">Only messages authored by this device can be edited/deleted. The control plane enforces the current revision and device signature.</p>
          <div className="space-y-2">
            {runtime.e2eeOwnedMessages.slice().reverse().map((item) => (
              <div key={item.messageId} className="flex items-center justify-between gap-2 rounded-lg border border-slate-800 bg-slate-950 p-2">
                <div className="min-w-0">
                  <p className="break-all font-mono text-xs text-slate-300">{item.messageId}</p>
                  <p className="text-xs text-slate-400">revision {item.revision} · {item.deleted ? 'deleted' : (item.expiresAt ? `expires ${new Date(item.expiresAt * 1000).toLocaleString()}` : 'no expiry')}</p>
                </div>
                {!item.deleted && <div className="flex shrink-0 gap-1">
                  <button type="button" className="rounded border border-slate-700 px-2 py-1 text-xs text-cyan-200" onClick={() => { setMessageEditId(item.messageId); setMessageEditText(''); }}>Edit</button>
                  <button type="button" className="rounded border border-rose-500/30 px-2 py-1 text-xs text-rose-200" onClick={() => {
                    const ok = native?.mutateE2eeGroupMessage(item.messageId, 'DELETE', null) === true;
                    setLastEvent(ok ? 'Signed message deletion recorded' : 'Message deletion failed or is still offline');
                    refresh();
                  }}>Delete</button>
                </div>}
              </div>
            ))}
          </div>
          {messageEditId && (
            <div className="space-y-2 border-t border-slate-800 pt-2">
              <p className="break-all text-xs text-cyan-200">Editing {messageEditId}</p>
              <textarea value={messageEditText} onChange={(event) => setMessageEditText(event.target.value)} rows={2} maxLength={16384} placeholder="Replacement message text" className="w-full rounded-lg border border-slate-700 bg-slate-950 p-2 text-xs text-white" />
              <div className="flex gap-2">
                <button type="button" className={primaryClass} disabled={!messageEditText.trim() || new TextEncoder().encode(messageEditText).length > 16384} onClick={() => {
                  const ok = native?.mutateE2eeGroupMessage(messageEditId, 'EDIT', messageEditText) === true;
                  setLastEvent(ok ? 'Signed message edit committed' : 'Message edit failed; check connection, expiry and revision');
                  if (ok) { setMessageEditId(''); setMessageEditText(''); }
                  refresh();
                }}>Save edit</button>
                <button type="button" className={actionClass} onClick={() => { setMessageEditId(''); setMessageEditText(''); }}>Cancel</button>
              </div>
            </div>
          )}
        </section>
      )}
      </div>

<div hidden={activeTab !== 'messages'}>
      <div className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="text-sm font-semibold text-white">Destination-aware routing</div>
        <p className="text-xs leading-relaxed text-slate-400">Your node ID: <span className="break-all font-mono text-cyan-200">{runtime.localNodeId || "Available when the mesh is running"}</span></p>
        <input value={directDestination} onChange={(event) => setDirectDestination(event.target.value.replace(/[^A-Za-z0-9_-]/g, "").slice(0, 32))}
          placeholder="Destination node ID" maxLength={32}
          className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm font-mono text-white outline-none focus:border-cyan-400" />
        <textarea value={directMessage} onChange={(event) => setDirectMessage(event.target.value)} rows={2} maxLength={120}
          placeholder="Directed message (up to 120 UTF-8 bytes)"
          className="w-full resize-y rounded-lg border border-slate-700 bg-slate-950 p-3 text-sm text-white outline-none focus:border-cyan-400" />
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-xs text-slate-400">{new TextEncoder().encode(directMessage).length}/120 bytes · unknown routes flood to discover a path</span>
          <button className={primaryClass} disabled={!runtime.native || !runtime.running || !/^[A-Za-z0-9_-]{1,32}$/.test(directDestination) || directDestination === runtime.localNodeId || !directMessage.trim() || new TextEncoder().encode(directMessage).length > 120}
            onClick={() => {
              const accepted = native?.sendDirectMessage(directDestination, directMessage.trim()) === true;
              setLastEvent(accepted ? "Directed message accepted into encrypted outbox" : "Directed message was not accepted");
              if (accepted) setDirectMessage("");
            }}>Send to node</button>
        </div>
      </div>
      <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2"><summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Delivery receipts and technical evidence</summary><div className="mt-2 space-y-3"><section className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-3">
          <div>
            <h3 className="text-sm font-semibold text-white">Group delivery evidence</h3>
            <p className="mt-1 text-xs text-slate-400">Persisted v7 snapshot and member-receipt evidence; undispatched queued rows can be cancelled.</p>
          </div>
          <span className={`rounded-lg border px-2 py-1 text-xs font-semibold ${runtime.groupCapabilityStatus.dataTransfersEnabled ? 'border-emerald-500/30 bg-emerald-500/5 text-emerald-200' : 'border-amber-500/30 bg-amber-500/5 text-amber-200'}`}>{runtime.groupCapabilityStatus.dataTransfersEnabled ? 'v7 experimental' : runtime.groupCapabilityStatus.optedIn ? 'v7 waiting' : 'v6 default'}</span>
        </div>
        {!runtime.groupDeliveryProgressStatus.available ? (
          <p className="rounded-lg border border-amber-500/20 bg-amber-500/5 p-3 text-xs text-amber-100">Delivery evidence is unavailable ({runtime.groupDeliveryProgressStatus.reason || 'unknown'}); no empty-state conclusion is shown.</p>
        ) : runtime.groupDeliveryProgressStatus.rows.length === 0 ? (
          <p className="rounded-lg border border-slate-800 bg-slate-950 p-3 text-xs text-slate-400">No durable v7 group deliveries are recorded on this device.</p>
        ) : (
          <ul className="space-y-2">
            {runtime.groupDeliveryProgressStatus.rows.map((delivery) => (
              <li key={delivery.messageId} className="rounded-lg border border-slate-800 bg-slate-950 p-3">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <p className="break-all font-mono text-xs text-slate-300">{delivery.messageId}</p>
                    <p className="mt-1 text-xs text-slate-200">{delivery.label}</p>
                    <p className="mt-1 text-xs text-slate-400">{delivery.deliveredRecipients}/{delivery.totalRecipients} delivered · {delivery.readRecipients} read · {delivery.attempts} dispatch attempts</p>
                  </div>
                  {delivery.state === 'QUEUED' && delivery.attempts === 0 && (
                    <button type="button" className="shrink-0 rounded-lg border border-rose-500/30 px-2 py-1 text-xs text-rose-200 hover:bg-rose-500/10"
                      onClick={() => {
                        const cancelled = native?.cancelGroupDeliveryMessage(delivery.messageId) === true;
                        setLastEvent(cancelled ? 'Group message cancellation recorded' : 'Message could not be cancelled; it may already be terminal');
                        refresh();
                      }}>Cancel</button>
                  )}
                </div>
                {delivery.members.length > 0 && (
                  <ul className="mt-2 divide-y divide-slate-800 border-t border-slate-800">
                    {delivery.members.map((member) => <li key={member.memberId} className="flex items-center justify-between gap-3 py-1.5 text-xs">
                      <span className="min-w-0 break-all font-mono text-slate-400">{member.memberId}</span>
                      <span className={member.receipt ? 'shrink-0 text-emerald-300' : 'shrink-0 text-amber-200'}>{member.receipt || 'unconfirmed'}</span>
                    </li>)}
                  </ul>
                )}
              </li>
            ))}
          </ul>
        )}
        <p className="text-xs leading-relaxed text-amber-100/70">Only signed receipts committed to the local database count as delivery evidence. Missing receipts are unconfirmed, not proof that a member is offline.</p>
      </section></div></details>
      </div>

<div hidden={activeTab !== 'messages'}>
      <div className="space-y-2 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><FileUp className="h-4 w-4 text-cyan-400" /> Files and voice</div>
        <div className="grid grid-cols-2 gap-2">
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.selectFile()}><FileUp className="h-4 w-4" /> Send file</button>
          <button className={actionClass} disabled={!runtime.native} onClick={() => native?.saveReceivedFile()}><FileDown className="h-4 w-4" /> Save received</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => {
            const cancelled = native?.cancelFileTransfer() === true;
            setLastEvent(cancelled ? 'File transfer cancellation requested' : 'No active file transfer could be cancelled');
          }}>Cancel transfer</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.toggleVoiceNote()}><Mic className="h-4 w-4" /> Record voice note</button>
          <button className={actionClass} disabled={!runtime.native} onClick={() => native?.playVoiceNote()}><MicOff className="h-4 w-4" /> Play latest voice</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.startLiveVoice(false)}><Activity className="h-4 w-4" /> Start live voice</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.startLiveVoice(true)}>Join live voice</button>
          <button className={actionClass} disabled={!runtime.native} onClick={() => native?.endLiveVoice()}>End live voice</button>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">File transfer is limited to 10 MiB per file. Microphone and file permissions are requested only after you invoke the corresponding action.</p>
      </div>
      </div>

<div hidden={activeTab !== 'network'}>
      <div className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Wifi className="h-4 w-4 text-cyan-400" /> Local radio options</div>
        <div className="grid grid-cols-2 gap-2">
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.resumeWifiAware()}>Use Wi-Fi Aware</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.discoverWifiDirect()}>Discover Wi-Fi Direct</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.createWifiDirectGroup()}>Create Wi-Fi Direct group</button>
          <button className={primaryClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.startLocalOnlyHotspot()}>Start local-only hotspot</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.stopLocalOnlyHotspot()}>Stop local-only hotspot</button>
        </div>
        <p className="text-xs leading-relaxed text-slate-400">A local-only hotspot lets nearby devices join this mesh without a router. It has no Internet access; Android shows the Wi-Fi name and password after startup.</p>
        <label className="block text-xs text-slate-400" htmlFor="wifi-peer-address">Wi-Fi Direct peer address</label>
        <div className="flex gap-2">
          <input id="wifi-peer-address" value={wifiAddress} onChange={(event) => setWifiAddress(event.target.value)}
            placeholder="AA:BB:CC:DD:EE:FF" className="min-w-0 flex-1 rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
          <button className={actionClass} disabled={!runtime.native || !runtime.running || !wifiAddress.trim()} onClick={() => native?.connectWifiDirect(wifiAddress.trim())}>Connect</button>
        </div>
      </div>
      </div>

<div hidden={activeTab !== 'network'}>
      <div className="space-y-3 rounded-xl border border-cyan-900/60 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Network className="h-4 w-4 text-cyan-300" /> Offline IPv4 network</div>
        <p className="text-xs leading-relaxed text-slate-400">Create a private IP network between participating MeshNet devices. Android asks for VPN permission before the tunnel starts.</p>
        <div className="grid grid-cols-2 gap-2">
          <button className={primaryClass} disabled={!runtime.native || !runtime.running || runtime.offlineNetworkRunning} onClick={() => native?.startOfflineNetwork()}>Start IP mesh</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.offlineNetworkRunning} onClick={() => native?.stopOfflineNetwork()}>Stop IP mesh</button>
        </div>
        {runtime.offlineNetworkRunning ? (
          <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950 p-3">
            <div className="text-xs uppercase tracking-wide text-slate-400">This device's mesh IP</div>
            <div className="break-all font-mono text-sm text-cyan-200">{runtime.offlineNodeIp}</div>
            <div className="text-xs uppercase tracking-wide text-slate-400">Offline web portal</div>
            <div className="break-all font-mono text-xs text-slate-300">{runtime.offlinePortalUrl || 'Starting local portal…'}</div>
            <button className={actionClass + ' w-full'} disabled={!runtime.offlinePortalUrl} onClick={() => native?.openOfflinePortal()}>Open offline portal</button>
          </div>
        ) : null}
        <p className="text-xs leading-relaxed text-amber-200/80">Only the private 100.64.0.0/10 mesh range is routed through this VPN. It does not create public Internet access or share mobile data. Use the portal or node IP addresses for services hosted by mesh devices.</p>
      </div>
      </div>

<div hidden={activeTab !== 'wallet'}>
      <div className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Wallet className="h-4 w-4 text-cyan-400" /> Offline wallet-to-wallet transfer</div>
        <p className="text-xs leading-relaxed text-slate-400">This is a local voucher wallet for testing device-to-device transfer flows. Its units are not cash, cryptocurrency, a bank balance or a guaranteed global balance.</p>
        <p className="break-all text-xs text-slate-300">This device address: {runtime.offlineWalletAddress || (native ? "Creating local key…" : "Available in the Android APK")}</p>
        <div className="flex flex-wrap gap-2">
          <button type="button" className={actionClass} disabled={!runtime.native} onClick={() => {
            const address = native?.getOfflineWalletAddress().trim() || '';
            setRuntime(current => ({ ...current, offlineWalletAddress: address || null }));
            setLastEvent(address ? 'Local wallet address refreshed' : 'Local wallet address is unavailable');
          }}>Refresh address</button>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.offlineWalletAddress} onClick={() => native?.copyOfflineWalletAddress()}>Copy my wallet address</button>
        </div>
        <label className="block text-xs text-slate-400" htmlFor="offline-wallet-recipient">Recipient MeshNet wallet address (64 hex characters)</label>
        <input id="offline-wallet-recipient" value={offlineRecipient} onChange={(event) => setOfflineRecipient(event.target.value)}
          placeholder="Recipient local wallet address" className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
        <label className="block text-xs text-slate-400" htmlFor="offline-wallet-amount">Amount (integer minor units)</label>
        <input id="offline-wallet-amount" inputMode="numeric" value={offlineAmount} onChange={(event) => setOfflineAmount(event.target.value.replace(/[^0-9]/g, ''))}
          placeholder="e.g. 1250" className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
        <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950/70 p-3">
          <div className="flex items-center justify-between gap-2">
            <div className="text-xs font-semibold text-slate-200">Daily offline spending guard</div>
            <span className={runtime.offlineWalletBudget.enabled ? 'text-xs font-semibold text-emerald-300' : 'text-xs text-slate-400'}>{runtime.offlineWalletBudget.enabled ? 'ENABLED' : 'DISABLED'}</span>
          </div>
          <p className="text-xs leading-relaxed text-slate-400">Stored on this device. The cap counts each signed outgoing voucher before radio transmission, including unconfirmed transfers.</p>
          <div className="grid grid-cols-2 gap-2 text-xs">
            <div><span className="text-slate-400">Used today</span><div className="mt-1 font-semibold text-slate-200">{runtime.offlineWalletBudget.spentToday.toLocaleString()} local units</div></div>
            <div><span className="text-slate-400">Remaining</span><div className="mt-1 font-semibold text-slate-200">{runtime.offlineWalletBudget.enabled ? runtime.offlineWalletBudget.remaining.toLocaleString() : 'No cap'}</div></div>
          </div>
          {runtime.offlineWalletBudget.alertDue && <p className="text-xs font-medium text-amber-300">Spending has reached the configured {runtime.offlineWalletBudget.alertPercent}% alert threshold.</p>}
          {runtime.offlineWalletBudget.clockRollbackDetected && <p className="text-xs text-rose-300">Device clock rollback detected. New offline spending is locked to prevent resetting the daily cap.</p>}
          <label className="block text-xs text-slate-400" htmlFor="offline-wallet-daily-cap">Daily cap (whole local units)</label>
          <input id="offline-wallet-daily-cap" inputMode="numeric" value={dailyBudgetCap} onChange={(event) => setDailyBudgetCap(event.target.value.replace(/[^0-9]/g, ''))}
            placeholder={runtime.offlineWalletBudget.dailyCap ? String(runtime.offlineWalletBudget.dailyCap) : 'e.g. 50000'} className="min-h-10 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 text-sm text-white outline-none focus:border-cyan-400" />
          <label className="block text-xs text-slate-400" htmlFor="offline-wallet-alert-percent">Alert threshold (%)</label>
          <input id="offline-wallet-alert-percent" inputMode="numeric" value={budgetAlertPercent} onChange={(event) => setBudgetAlertPercent(event.target.value.replace(/[^0-9]/g, '').slice(0, 3))}
            placeholder={String(runtime.offlineWalletBudget.alertPercent || 80)} className="min-h-10 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 text-sm text-white outline-none focus:border-cyan-400" />
          <div className="flex flex-wrap gap-2">
            <button type="button" className={actionClass} disabled={!runtime.native || !/^[1-9][0-9]{0,12}$/.test(dailyBudgetCap) || (budgetAlertPercent !== '' && !/^(?:[1-9]|[1-9][0-9]|100)$/.test(budgetAlertPercent))}
              onClick={() => { const alert = Number(budgetAlertPercent) || runtime.offlineWalletBudget.alertPercent || 80; const saved = native?.setOfflineWalletBudget(true, Number(dailyBudgetCap), alert) === true; setLastEvent(saved ? 'Daily offline wallet cap saved and enforced' : 'Could not save daily wallet cap'); if (saved) refresh(); }}>Save and enable cap</button>
            <button type="button" className={actionClass} disabled={!runtime.native || !runtime.offlineWalletBudget.enabled}
              onClick={() => { const alert = Number(budgetAlertPercent) || runtime.offlineWalletBudget.alertPercent || 80; const saved = native?.setOfflineWalletBudget(false, runtime.offlineWalletBudget.dailyCap, alert) === true; setLastEvent(saved ? 'Daily offline wallet cap disabled' : 'Could not disable daily wallet cap'); if (saved) refresh(); }}>Disable cap</button>
          </div>
        </div>
        <button className={primaryClass} disabled={!runtime.native || !runtime.running || !/^[0-9a-f]{64}$/i.test(offlineRecipient) || !/^[1-9][0-9]{0,12}$/.test(offlineAmount)}
          onClick={() => { const sent = native?.sendOfflinePayment(offlineRecipient.trim().toLowerCase(), Number(offlineAmount)) === true; setLastEvent(sent ? "Signed offline transfer queued · waiting for recipient acknowledgement" : "Offline wallet transfer was not queued"); if (sent) setOfflineAmount(""); }}>
          Send signed transfer over local mesh
        </button>
        {runtime.offlineWalletTransfers.some((transfer) => transfer.status !== 'RECEIVED') && (
          <button className={actionClass} disabled={!runtime.native || !runtime.running}
            onClick={() => { const queued = native?.retryPendingOfflinePayments() ?? 0; setLastEvent(`Requeued ${queued} unconfirmed offline wallet transfers`); refresh(); }}>
            Retry unconfirmed transfers
          </button>
        )}
        <p className="text-xs leading-relaxed text-amber-200/80">The recipient verifies and saves the voucher, then returns a signed acknowledgement that the sender verifies. These are provisional local-unit receipts, not real currency or blockchain settlement. Offline software still cannot guarantee a global balance or prevent double-spending across disconnected devices. Do not use this prototype for money or valuable assets.</p>
        <details className="rounded-xl border border-slate-800 bg-slate-950/40 p-2">
          <summary className="cursor-pointer px-2 py-2 text-sm font-semibold text-slate-200">Advanced: escrow, settlement and delivery verification</summary>
          <div className="mt-2 space-y-3">
        <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950/70 p-3">
          <div className="flex items-center justify-between gap-2">
            <div className="text-xs font-semibold text-slate-200">Indexed escrow settlement (read-only)</div>
            <span className="text-xs text-slate-400">{runtime.settlementLookup.busy ? 'LOOKING UP' : runtime.settlementLookup.available ? 'INDEXED EVENT' : 'NOT LOADED'}</span>
          </div>
          <p className="text-xs leading-relaxed text-slate-400">Looks up a finalized Anchor escrow event by order address using the signed control plane. It does not send funds, confirm an unindexed payment, or change the offline local-unit wallet.</p>
          <label className="block text-xs text-slate-400" htmlFor="settlement-order-pda">Order address (Base58)</label>
          <input id="settlement-order-pda" value={settlementOrderPda} onChange={(event) => setSettlementOrderPda(event.target.value.trim())} maxLength={100} spellCheck={false} autoCapitalize="none" placeholder="Solana order PDA" className="min-h-10 w-full rounded-lg border border-slate-700 bg-slate-900 px-2 font-mono text-xs text-white" />
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || runtime.settlementLookup.busy || !/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(settlementOrderPda)} onClick={() => {
            const queued = native?.lookupFinalizedSettlement(settlementOrderPda) === true;
            setLastEvent(queued ? 'Read-only finalized settlement lookup queued' : 'Settlement lookup could not be queued');
            refresh();
          }}>Look up finalized event</button>
          {!runtime.settlementLookup.available ? (
            <p className="text-xs text-slate-400">{runtime.settlementLookup.reason || 'No indexed settlement loaded.'}</p>
          ) : runtime.settlementLookup.record ? (
            <div className="space-y-1 break-all text-xs text-slate-300">
              <div>Status: <span className="font-semibold text-cyan-200">{runtime.settlementLookup.record.status || 'UNKNOWN'}</span></div>
              <div>Order: {runtime.settlementLookup.record.order_pda || runtime.settlementLookup.orderPda}</div>
              <div>Transaction: {runtime.settlementLookup.record.tx_signature || '—'}</div>
              <div>Program: {runtime.settlementLookup.record.program_id || '—'}</div>
              <div>Amount (base units): {String(runtime.settlementLookup.record.amount_base_units ?? '—')}</div>
              <div>Slot: {runtime.settlementLookup.record.slot ?? '—'} · Block time: {runtime.settlementLookup.record.block_time ? new Date(runtime.settlementLookup.record.block_time * 1000).toLocaleString() : '—'}</div>
              <div>Mint: {runtime.settlementLookup.record.mint || '—'}</div>
            </div>
          ) : null}
        </div>

        <div className="space-y-3 rounded-lg border border-cyan-500/25 bg-slate-950/70 p-3">
          <div className="text-xs font-semibold text-slate-200">Bilateral settlement and chain-finalized wallet reconciliation</div>
          <p className="text-xs leading-relaxed text-slate-400">Both named parties must sign the same order, amount and evidence digest. The two ledger entries remain PENDING until the configured finalized escrow indexer reports the matching order and amount. This does not transfer funds or settle the offline local-unit wallet.</p>
          <div className="grid grid-cols-2 gap-2">
            <label className="block text-xs text-slate-400">Buyer device ID
              <input value={settlementBuyerId} onChange={(event) => setSettlementBuyerId(event.target.value.trim())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
            </label>
            <label className="block text-xs text-slate-400">Provider device ID
              <input value={settlementProviderId} onChange={(event) => setSettlementProviderId(event.target.value.trim())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
            </label>
          </div>
          <label className="block text-xs text-slate-400">Amount in configured token base units
            <input type="number" min="1" value={settlementAmountBaseUnits} onChange={(event) => setSettlementAmountBaseUnits(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-white" />
          </label>
          <label className="block text-xs text-slate-400">Shared evidence SHA-256
            <input value={settlementEvidenceHash} onChange={(event) => setSettlementEvidenceHash(event.target.value.trim().toLowerCase())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
          </label>
          <button type="button" className={primaryClass} disabled={!runtime.native || !runtime.running || !/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(settlementOrderPda) || settlementBuyerId.length < 16 || settlementProviderId.length < 16 || !Number.isSafeInteger(Number(settlementAmountBaseUnits)) || Number(settlementAmountBaseUnits) <= 0 || !/^[a-f0-9]{64}$/.test(settlementEvidenceHash)} onClick={() => {
            try {
              const result = JSON.parse(native?.recordBilateralSettlementConsent(
                settlementOrderPda.trim(), settlementBuyerId, settlementProviderId, Number(settlementAmountBaseUnits), settlementEvidenceHash
              ) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Review and confirm this bilateral consent on Android' : 'Settlement consent was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Settlement consent failed'); }
          }}>Sign bilateral settlement consent</button>
          <div className="flex flex-wrap gap-2">
            <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || !settlementOrderPda.trim()} onClick={() => {
              try {
                const result = JSON.parse(native?.settlementReconciliation(settlementOrderPda.trim()) || '{}') as typeof settlementProjection;
                setSettlementProjection(result);
                setLastEvent(result.finalizedEventIndexed ? 'Loaded chain-finalized bilateral reconciliation' : 'No finalized bilateral reconciliation is available');
              } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Settlement reconciliation unavailable'); }
            }}>Reconcile finalized event</button>
            <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || !settlementOrderPda.trim()} onClick={() => {
              try {
                const result = JSON.parse(native?.settlementLedger(settlementOrderPda.trim()) || '{}') as { entries?: typeof settlementProjection.entries; moneyMovementProven?: boolean };
                setSettlementProjection({ ...settlementProjection, entries: result.entries });
                setLastEvent(result.moneyMovementProven ? 'Both chain-backed ledger entries are confirmed' : 'Ledger is pending or lacks chain proof');
              } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Settlement ledger unavailable'); }
            }}>Load my ledger entry</button>
          </div>
          {settlementProjection.orderId && <div className="space-y-1 rounded border border-slate-800 p-2 text-xs text-slate-300">
            <div>Order {settlementProjection.orderId} · chain {settlementProjection.status || 'not finalized'}</div>
            <div>Arithmetic balance: {settlementProjection.arithmeticallyBalanced ? 'balanced' : 'not confirmed'}</div>
            {settlementProjection.entries?.map((entry, index) => <div key={index} className="break-all">{entry.side || (entry.ownerDeviceId === settlementBuyerId ? 'DEBIT' : 'CREDIT')} · {entry.state} · {entry.amountBaseUnits || ''} base units · {entry.ownerDeviceId}</div>)}
          </div>}
        </div>
        <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950/70 p-3">
          <div className="text-xs font-semibold text-slate-200">Receiver-signed delivery attestation</div>
          <p className="text-xs leading-relaxed text-slate-400">The receiving enrolled device signs the transfer/session byte counts. The server checks the session cap and gateway-observed downstream bytes. This attestation alone is not payable.</p>
          <div className="grid grid-cols-2 gap-2">
            <label className="block text-xs text-slate-400">Gateway session ID
              <input value={receiverSessionId} onChange={(event) => setReceiverSessionId(event.target.value.trim())} maxLength={64} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
            </label>
            <label className="block text-xs text-slate-400">Transfer ID
              <input value={receiverTransferId} onChange={(event) => setReceiverTransferId(event.target.value.trim())} maxLength={96} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 font-mono text-xs text-white" />
            </label>
            <label className="block text-xs text-slate-400">Bytes accepted
              <input type="number" min="0" value={receiverBytesAccepted} onChange={(event) => setReceiverBytesAccepted(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-white" />
            </label>
            <label className="block text-xs text-slate-400">Bytes delivered
              <input type="number" min="0" value={receiverBytesDelivered} onChange={(event) => setReceiverBytesDelivered(event.target.value)} className="mt-1 min-h-10 w-full rounded-lg border border-slate-700 bg-black px-2 text-xs text-white" />
            </label>
          </div>
          <button type="button" className={actionClass} disabled={!runtime.native || !runtime.running || receiverSessionId.length < 16 || receiverTransferId.length < 8 || !Number.isSafeInteger(Number(receiverBytesAccepted)) || !Number.isSafeInteger(Number(receiverBytesDelivered)) || Number(receiverBytesAccepted) < 0 || Number(receiverBytesDelivered) < 0 || Number(receiverBytesDelivered) > Number(receiverBytesAccepted)} onClick={() => {
            try {
              const result = JSON.parse(native?.recordSignedReceiverUsage(
                receiverSessionId, receiverTransferId, Number(receiverBytesAccepted), Number(receiverBytesDelivered)
              ) || '{}') as { pendingConfirmation?: boolean };
              setLastEvent(result.pendingConfirmation ? 'Confirm the signed receiver delivery receipt on Android' : 'Receiver attestation was not accepted');
            } catch (error) { setLastEvent(error instanceof Error ? error.message : 'Receiver attestation failed'); }
          }}>Sign receiver usage receipt</button>
        </div>
          </div>
        </details>
        {(runtime.offlineWalletTransfers.length > 0 || runtime.offlineWalletReceipts.length > 0) && (
          <div className="space-y-2 border-t border-slate-800 pt-3">
            <div className="text-xs font-semibold text-slate-300">Recent wallet activity</div>
            {runtime.offlineWalletTransfers.slice().reverse().map((transfer) => (
              <div key={transfer.id} className="flex items-center justify-between gap-3 text-xs">
                <span className="min-w-0 truncate text-slate-400">Sent to {transfer.recipient.slice(0, 12)}… · {transfer.amountMinor} local units</span>
                <span className={transfer.status === 'RECEIVED' ? 'shrink-0 text-emerald-300' : 'shrink-0 text-amber-300'}>{transfer.status === 'RECEIVED' ? 'Recipient confirmed' : 'Awaiting acknowledgement'}</span>
              </div>
            ))}
            {runtime.offlineWalletReceipts.slice().reverse().map((receipt) => (
              <div key={receipt.id} className="text-xs text-emerald-300">
                Received {receipt.amountMinor} local units from {receipt.sender.slice(0, 12)}…
              </div>
            ))}
          </div>
        )}
      </div>
      </div>

<div hidden={activeTab !== 'wallet'}>
      <div className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white"><Wallet className="h-4 w-4 text-cyan-400" /> Devnet wallet</div>
        <p className="text-xs leading-relaxed text-slate-400">Online integrations are controlled in Settings. {onlineDescription}</p>
        <button type="button" className={actionClass} onClick={() => navigateToTab('settings')}>Open settings</button>
        <div className="flex flex-wrap gap-2">
          <button className={actionClass} disabled={!runtime.native || !runtime.onlineIntegrationsEnabled || runtime.walletBusy}
            onClick={() => native?.connectWallet()}><Wallet className="h-4 w-4" /> Connect Solana Devnet wallet</button>
          <button className={actionClass} disabled={!runtime.native || !runtime.walletAddress || runtime.walletBusy}
            onClick={() => native?.disconnectWallet()}>Disconnect wallet</button>
        </div>
        {runtime.walletAddress && <p className="break-all text-xs text-emerald-300">Authorized address: {runtime.walletAddress}</p>}
        {runtime.onlineIntegrationsEnabled && runtime.walletAddress && (
          <div className="space-y-2 border-t border-slate-800 pt-3">
            <div className="text-xs font-semibold text-slate-300">Send SOL on Devnet (online)</div>
            <label className="block text-xs text-slate-400" htmlFor="solana-devnet-recipient">Recipient Solana address</label>
            <input id="solana-devnet-recipient" value={solanaRecipient} onChange={(event) => setSolanaRecipient(event.target.value.trim())}
              placeholder="Devnet recipient address" className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
            <label className="block text-xs text-slate-400" htmlFor="solana-devnet-amount">Amount in SOL (up to 9 decimals)</label>
            <input id="solana-devnet-amount" inputMode="decimal" value={solanaAmount} onChange={(event) => setSolanaAmount(event.target.value.replace(/[^0-9.]/g, '').replace(/(\..*)\./g, '$1'))}
              placeholder="0.01" className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 text-sm text-white outline-none focus:border-cyan-400" />
            <button className={primaryClass}
              disabled={!runtime.native || runtime.walletBusy || !/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(solanaRecipient) || !/^(?:0|[1-9][0-9]*)(?:\.[0-9]{1,9})?$/.test(solanaAmount) || Number(solanaAmount) <= 0}
              onClick={() => {
                const accepted = native?.sendSolanaDevnetTransfer(solanaRecipient.trim(), solanaAmount.trim()) === true;
                setLastEvent(accepted
                  ? 'Devnet transfer request accepted by Android; waiting for wallet authorization'
                  : 'Android did not start the Devnet transfer; check native feedback');
              }}>
              Send SOL using connected wallet
            </button>
            <p className="text-xs leading-relaxed text-amber-200/80">This action requires internet, wallet approval, and an MWA wallet that supports sign-and-send. It sends native SOL on Devnet only; it is separate from the offline local-unit wallet and does not send mainnet funds.</p>
          </div>
        )}
        <p className="text-xs leading-relaxed text-slate-400">Online integrations are off by default. Enabling this setting permits the explicitly requested wallet adapter and Devnet RPC flow only; it does not enable cloud messaging, analytics, telemetry, remote fonts, or automatic uploads.</p>
      </div>
      </div>
    </div>

<div hidden={activeTab !== 'library'}>
      <div className="space-y-3 rounded-xl border border-slate-800 bg-[#0A0B0D] p-3">
        <div className="flex items-center justify-between gap-2">
          <div>
            <div className="text-sm font-semibold text-white">Offline library</div>
            <p className="mt-1 text-xs leading-relaxed text-slate-400">Publish public files to the group, or issue an owner-signed private grant to one verified active device. No cloud account is required.</p>
          </div>
          <button className={primaryClass} disabled={!runtime.native || !runtime.running} onClick={() => native?.selectOfflineContent()}>Publish public</button>
        </div>
        <div className="space-y-2 rounded-lg border border-slate-800 bg-slate-950/60 p-3">
          <label className="block text-xs font-medium text-slate-300" htmlFor="private-file-recipient">Private-file recipient (active, key-verified member)</label>
          <select id="private-file-recipient" value={privateFileRecipient} onChange={(event) => setPrivateFileRecipient(event.target.value)}
            className="min-h-11 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 text-xs text-white" disabled={!runtime.native || !runtime.running || runtime.privateFileRecipients.length === 0}>
            <option value="">Select a group member</option>
            {runtime.privateFileRecipients.map((recipient) => <option key={recipient.nodeId} value={recipient.nodeId}>{recipient.label}</option>)}
          </select>
          <button className={actionClass} disabled={!runtime.native || !runtime.running || !privateFileRecipient}
            onClick={() => native?.selectPrivateOfflineContent(privateFileRecipient)}>Choose file and publish privately</button>
          <p className="text-xs text-slate-400">Peer labels are truncated device IDs, not verified personal names. Confirm the recipient's device identity out of band before granting access.</p>
          {runtime.privateFileRecipients.length === 0 && <p className="text-xs text-slate-400">No other locally verified ACTIVE group member is available. Membership sync may be needed.</p>}
        </div>
        <div className="flex gap-2">
          <input value={libraryQuery} onChange={(event) => setLibraryQuery(event.target.value)}
            onKeyDown={(event) => { if (event.key === 'Enter' && libraryQuery.trim()) { try { const rows = JSON.parse(native?.searchOfflineLibrary(libraryQuery.trim()) || '[]'); setLibrarySearchResults(Array.isArray(rows) ? rows : []); } catch { setLibrarySearchResults([]); } } }}
            placeholder="Search authorized offline content" aria-label="Search authorized offline content"
            className="min-h-11 min-w-0 flex-1 rounded-lg border border-slate-700 bg-slate-950 px-3 text-xs text-white" />
          <button className={actionClass} disabled={!runtime.native || !runtime.running || !libraryQuery.trim()}
            onClick={() => { try { const rows = JSON.parse(native?.searchOfflineLibrary(libraryQuery.trim()) || '[]'); setLibrarySearchResults(Array.isArray(rows) ? rows : []); } catch { setLibrarySearchResults([]); } }}>Search</button>
        </div>
        {librarySearchResults.length > 0 && <div className="rounded-lg border border-cyan-500/20 bg-cyan-500/5 p-3">
          <div className="mb-2 text-xs font-semibold text-cyan-200">Authorized search results</div>
          {librarySearchResults.map((item) => <div key={item.id} className="flex justify-between gap-3 border-t border-slate-800 py-2 text-xs">
            <span className="min-w-0 break-all text-slate-200">{item.name}</span><span className="shrink-0 text-slate-400">{(item.size / 1024).toFixed(1)} KiB</span>
          </div>)}
        </div>}
        <div className="flex items-center justify-between text-xs text-slate-400">
          <span>{runtime.offlineLibrary.filter((item) => item.local).length} stored locally</span>
          <span>{runtime.offlineLibrary.filter((item) => !item.local).length} discovered on mesh</span>
        </div>
        {runtime.offlineLibrary.length === 0 ? (
          <p className="rounded-lg border border-dashed border-slate-700 p-4 text-center text-xs text-slate-400">No published or discovered content yet. Publish a document or media file to seed this offline library.</p>
        ) : (
          <div className="space-y-2">
            {runtime.offlineLibrary.map((item) => (
              <div key={item.id} className="rounded-xl border border-slate-800 bg-slate-950/70 p-3">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="break-all text-xs font-semibold text-slate-100">{item.name}</div>
                    <div className="mt-1 text-xs text-slate-400">{(item.size / 1024).toFixed(1)} KiB · {item.local ? 'Available on this device' : `Shared by ${item.origin || 'another node'}`}</div>
                    {item.visibility === 'PRIVATE' && <div className="mt-1 text-xs font-semibold text-amber-300">PRIVATE · owner-authorized READ / DOWNLOAD</div>}
                    <div className="mt-1 break-all font-mono text-xs text-slate-400">{item.id}</div>
                  </div>
                  {item.local ? (
                    <div className="flex flex-col gap-2">
                      {item.visibility === 'PRIVATE' && item.ownerId === runtime.localNodeId && (
                        <>
                          <button className={actionClass} disabled={!runtime.running || !privateFileRecipient}
                            onClick={() => { const ok = native?.grantPrivateOfflineContent(item.id, privateFileRecipient) === true; setLastEvent(ok ? 'Private grant queued' : 'Could not queue private grant'); refresh(); }}>Grant to selected</button>
                          <button className={actionClass} disabled={!runtime.running || !privateFileRecipient}
                            onClick={() => { const ok = native?.revokePrivateOfflineContent(item.id, privateFileRecipient) === true; setLastEvent(ok ? 'Signed revocation queued' : 'Could not queue revocation'); refresh(); }}>Revoke selected</button>
                        </>
                      )}
                      <button className={actionClass} onClick={() => { if (native?.removeOfflineContent(item.id)) refresh(); }}>Remove local copy</button>
                    </div>
                  ) : (
                    <button className={primaryClass} disabled={!runtime.running || item.pending} onClick={() => { const accepted = native?.requestOfflineContent(item.id) === true; setLastEvent(accepted ? `Requested ${item.name}` : `Could not request ${item.name}`); refresh(); }}>{item.pending ? 'Pending' : 'Get'}</button>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
        <p className="text-xs leading-relaxed text-amber-200/80">Private grants are owner-signed and gate READ / DOWNLOAD for the selected device. Private file contents use recipient-specific end-to-end encryption: each recipient gets a distinct AES-256-GCM content key delivered over its authenticated Olm device session. Grant and catalogue metadata are not all end-to-end encrypted. Revocation is replayed to offline peers and blocks future authorized retrieval, but cannot erase copies already downloaded. Public files remain group-visible. Each file is limited to 10 MiB; local storage is capped at 100 MiB; downloads are SHA-256 checked before promotion.</p>
      </div>
      </div>

<div hidden={activeTab !== 'activity'}>
      <div className="rounded-xl border border-slate-800 bg-slate-950/70 p-3">
        <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wide text-slate-400"><Network className="h-4 w-4 text-cyan-400" /> Latest native event</div>
        <p className="mt-2 break-words text-xs leading-relaxed text-slate-300">{lastEvent}</p>
        <button className="mt-3 text-xs text-cyan-300 underline underline-offset-4" onClick={refresh}>Refresh device status</button>
      </div>
      </div>
    </section>
  );
}

function SmartphoneIcon() {
  return <svg viewBox="0 0 24 24" aria-hidden="true" className="h-6 w-6 text-cyan-300" fill="none" stroke="currentColor" strokeWidth="1.8">
    <rect x="6" y="2.5" width="12" height="19" rx="2" /><path d="M10 18.5h4" />
  </svg>;
}
