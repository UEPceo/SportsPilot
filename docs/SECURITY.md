# Security
No secrets belong in source control or logs. Android Keystore is the intended secret boundary if authorized provider credentials are ever required. PAPER must not access LIVE secrets. LIVE execution is not implemented. Validate external inputs, use structured redacted logs and retain audit records. No credential collection or bypass of provider controls.
