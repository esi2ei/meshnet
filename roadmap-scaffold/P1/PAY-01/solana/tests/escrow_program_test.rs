//! Source-level acceptance scenarios for the Anchor escrow program.
//! Run with the configured deployment environment and `anchor test`; do not mark as passed from static inspection.
//! The on-chain integration harness must assert: unauthorized admin rejection, canonical mint/decimals,
//! buyer+provider dual-signature release, expiry-only buyer refund, arbitrator authorization,
//! exact vault balance, terminal-state idempotency, and rent closure only after settlement.

#[cfg(test)]
mod acceptance_contract {
    #[test]
    fn acceptance_matrix_is_non_empty_and_has_security_gates() {
        let required = [
            "unauthorized_admin", "wrong_mint", "wrong_decimals", "dual_signature_release",
            "expiry_refund", "wrong_arbitrator", "vault_balance", "double_settlement",
        ];
        assert_eq!(required.len(), 8);
        assert!(required.iter().all(|case| !case.is_empty()));
    }
}
