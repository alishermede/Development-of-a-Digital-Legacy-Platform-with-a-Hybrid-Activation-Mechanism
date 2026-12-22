/**
 * Server side of the crypto core formats ({@code src/crypto-core/README.md}). The browser and the Mini App create
 * these values; the server only checks them: Ed25519 signatures of confirmations (format v2) and key checks,
 * safety codes and hashes of tokens. {@code test-vectors/crypto.json} in the repository root is shared with the
 * TypeScript tests, so both sides compute the same bytes (DIP-37).
 */
@NamedInterface("crypto")
package kz.dlp.shared.crypto;

import org.springframework.modulith.NamedInterface;
