/**
 * Shared test vectors for TypeScript and Java (DIP-37): test-vectors/crypto.json in the repository root.
 * The backend reads the same file (src/backend, CryptoVectorsTests) and must get the same values.
 *
 * Normal run: computes every value with the crypto core and compares it with the file.
 * WRITE_VECTORS=1 npx vitest run test/shared-vectors.test.ts writes the file again; review the diff before
 * committing it, because a change means that a format changed for the server too.
 */
import { readFileSync, writeFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { deriveRecoveryAuthKey } from "../src/account.js";
import { fromHex, toHex, utf8 } from "../src/encoding.js";
import { encodeConfirmation, identityFromSecretKey, safetyCode, signConfirmation, signKeyCheck } from "../src/identity.js";
import { argon2id, hkdfSha256, INFO_AUTHENTICATION } from "../src/kdf.js";
import { sodium } from "../src/sodium.js";

const FILE = new URL("../../../test-vectors/crypto.json", import.meta.url);
// RFC 8032 section 7.1, test 1.
const SEED = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60";
const MiB = 1024 * 1024;

const bytes = (length: number, start = 0) => Uint8Array.from({ length }, (_, i) => (start + i) % 256);

interface ConfirmationCase {
  name: string;
  ownerId: string;
  trustedPersonId: string;
  activationId: string;
  issuedAt: string;
  items: { capsuleId: string; keyVersion: number; recipientId: string; sealedShare: string }[];
}

const confirmations: ConfirmationCase[] = [
  {
    // The vector of vectors.test.ts, whose values were computed independently in Python.
    name: "short identifiers, checked in Python",
    ownerId: "owner-1",
    trustedPersonId: "person-1",
    activationId: "activation-1",
    issuedAt: "2026-12-10T10:00:00Z",
    items: [
      { capsuleId: "capsule-1", keyVersion: 1, recipientId: "recipient-1", sealedShare: "010203" },
      { capsuleId: "capsule-2", keyVersion: 3, recipientId: "recipient-1", sealedShare: "0405" },
    ],
  },
  {
    name: "UUIDs as the API sends them, two recipients of one capsule",
    ownerId: "3d6f0a51-7c2e-4b8a-9f13-5e7d2c4b1a90",
    trustedPersonId: "1a2b3c4d-0000-4000-8000-000000000001",
    activationId: "9c8b7a65-4321-4fed-8cba-0987654321ab",
    issuedAt: "2026-12-14T09:30:00.123Z",
    items: [
      {
        capsuleId: "6f1c2a7e-8b0d-4c55-9e2f-1d3a4b5c6d7e",
        keyVersion: 2,
        recipientId: "0b7e5f3a-2c1d-4e8f-9a6b-5c4d3e2f1a0b",
        sealedShare: toHex(bytes(84)),
      },
      {
        capsuleId: "6f1c2a7e-8b0d-4c55-9e2f-1d3a4b5c6d7e",
        keyVersion: 2,
        recipientId: "7d6c5b4a-3928-4716-a5b4-c3d2e1f0a9b8",
        sealedShare: toHex(bytes(84, 100)),
      },
    ],
  },
];

async function compute() {
  const s = await sodium();
  const pair = s.crypto_sign_seed_keypair(fromHex(SEED));
  const identity = await identityFromSecretKey(pair.privateKey);
  const publicKey = toHex(pair.publicKey);

  const confirmation = [];
  for (const c of confirmations) {
    const value = { ...c, items: c.items.map((i) => ({ ...i, sealedShare: fromHex(i.sealedShare) })) };
    confirmation.push({
      ...c,
      encoded: toHex(encodeConfirmation(value)),
      signature: toHex(await signConfirmation(identity, value)),
    });
  }

  const keyCheck = [];
  for (const challenge of [bytes(32), bytes(16, 200)]) {
    keyCheck.push({ challenge: toHex(challenge), signature: toHex(await signKeyCheck(identity, challenge)) });
  }

  const safety = [];
  for (const key of [pair.publicKey, s.crypto_sign_seed_keypair(bytes(32)).publicKey]) {
    const display = await safetyCode(key);
    safety.push({ publicKey: toHex(key), display, digits: display.replace(/ /g, "") });
  }

  const argon = [];
  for (const [password, opsLimit, memLimitBytes] of [
    ["password", 2, 64 * MiB],
    ["password", 3, 19 * MiB],
  ] as const) {
    const salt = utf8("somesaltsomesalt");
    const output = await argon2id(utf8(password), salt, { opsLimit, memLimitBytes });
    argon.push({ password, salt: toHex(salt), opsLimit, memLimitBytes, parallelism: 1, output: toHex(output) });
  }

  // The owner's authentication key: Argon2id of the NFKC password, then HKDF with an empty salt.
  // U+FB01 (fi ligature) and U+216B (Roman numeral twelve) change under NFKC.
  const ownerPassword = "paﬁssword-Ⅻ";
  const ownerSalt = bytes(16, 7);
  const master = await argon2id(utf8(ownerPassword.normalize("NFKC")), ownerSalt, { opsLimit: 2, memLimitBytes: 19 * MiB });
  const ownerAuthKey = await hkdfSha256(master, new Uint8Array(0), utf8(INFO_AUTHENTICATION), 32);

  const recovery = [];
  for (const key of [bytes(32), bytes(32, 128)]) {
    recovery.push({ recoveryKey: toHex(key), recoveryAuthKey: toHex(await deriveRecoveryAuthKey(key)) });
  }

  const tokens = [];
  for (const token of [bytes(32), bytes(32, 32)]) {
    tokens.push({
      token: toHex(token),
      base64url: Buffer.from(token).toString("base64url"),
      sha256: toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", token))),
    });
  }

  return {
    about:
      "Shared vectors of the crypto core (TypeScript) and the backend (Java), DIP-37. Bytes are lower-case hex. " +
      "Written by src/crypto-core/test/shared-vectors.test.ts with WRITE_VECTORS=1; do not edit by hand.",
    ed25519: { seed: SEED, publicKey },
    confirmationV2: {
      format:
        '"dl/v2/confirmation" 0x00 | str(ownerId) | str(trustedPersonId) | str(activationId) | str(issuedAt) | ' +
        "u32(item count) | per item: str(capsuleId) u32(keyVersion) str(recipientId) bytes(sealedShare); " +
        "str and bytes are a u32 big-endian length and the data, strings in UTF-8",
      cases: confirmation,
    },
    keyCheck: { format: '"dl/v1/key-check" 0x00 | challenge (at least 16 bytes)', cases: keyCheck },
    safetyCode: {
      format:
        'BLAKE2b-256 of "dl/v1/safety-code" | public key; first 8 bytes as a big-endian unsigned integer modulo 10^12, ' +
        "12 digits with leading zeros. The browser shows groups of four; the API (Person.safetyCode) sends the digits",
      cases: safety,
    },
    argon2id: { format: "Argon2id v1.3, 32-byte output", cases: argon },
    ownerAuthenticationKey: {
      format: 'HKDF-SHA-256(Argon2id(UTF-8(NFKC(password)), salt), salt = empty, info = "dl/v1/owner-authentication-key"), 32 bytes',
      cases: [
        {
          password: ownerPassword,
          salt: toHex(ownerSalt),
          opsLimit: 2,
          memLimitBytes: 19 * MiB,
          authenticationKey: toHex(ownerAuthKey),
        },
      ],
    },
    recoveryAuthenticationKey: {
      format: 'HKDF-SHA-256(recovery key, salt = empty, info = "dl/v1/recovery-authentication-key"), 32 bytes',
      cases: recovery,
    },
    tokenHash: {
      format: "SHA-256 of the 32 random bytes of a token (the server stores this, never the token)",
      cases: tokens,
    },
  };
}

describe("shared vectors (test-vectors/crypto.json)", () => {
  it("the crypto core computes exactly the values in the file", async () => {
    const computed = await compute();
    if (process.env.WRITE_VECTORS) writeFileSync(FILE, JSON.stringify(computed, null, 2) + "\n");
    const stored = JSON.parse(readFileSync(FILE, "utf8"));
    expect(computed).toEqual(stored);
  });

  it("keeps the values that were computed independently in Python and with the reference Argon2", () => {
    const stored = JSON.parse(readFileSync(FILE, "utf8"));
    const python = stored.confirmationV2.cases[0];
    expect(python.encoded.length / 2).toBe(163);
    expect(python.signature).toBe(
      "b4e0a4cea30660dce60d8248c7e78c899de838eac7d4f61ac405dd79769ef532" +
        "f3b90516ed1b43a3c2cf334d2bb7dd6c03b939ef96c45f05e66e363ca31d8207",
    );
    expect(stored.argon2id.cases.map((c: { output: string }) => c.output)).toEqual([
      "fc33b78139231d34b71626bd6245c1d72efa190ad605c3d8166a72adcedfa2c2",
      "ad076cfc1bba7680e5017d6afb1e614f8c4dfeb060d4fc7cd59d270be0084755",
    ]);
    expect(stored.recoveryAuthenticationKey.cases[0].recoveryAuthKey).toBe(
      "7c5a980249a110031be66993f77ad173d2c5eec9344401ee503c37180c9d8420",
    );
    expect(stored.keyCheck.cases[0].signature).toBe(
      "f17c9082ef3a88a0ecb0f91a8d79faba587952a23f48b54f07b17c8880ee9204" +
        "cfffbd859a77fce7e9da50dc44f80a727f1d79ac058b84f3429be30810779d0f",
    );
  });
});
