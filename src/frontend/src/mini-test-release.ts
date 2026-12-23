import {
  encryptContent,
  encryptField,
  generateCapsuleKey,
  sealTo,
  splitKey,
  utf8,
  wipe,
} from "../../crypto-core/src/index";
import { toBase64 } from "./owner-api";

/** Tests only: a capsule with real shares sealed to one recipient, for MockServer.miniSetup. */
export async function sealedCapsule(
  recipientKey: Uint8Array,
  { k = 2, n = 3 } = {},
) {
  const id = crypto.randomUUID(),
    key = generateCapsuleKey(),
    shares = await splitKey(key, k, n);
  const seal = async (share: Uint8Array) =>
    toBase64(await sealTo(recipientKey, share));
  const sealed = await Promise.all(shares.map(seal));
  const bad = shares.map((share) => {
    const changed = share.slice();
    changed[10] ^= 1;
    return changed;
  });
  const capsule = {
    id,
    keyVersion: 1,
    k,
    encryptedTitle: toBase64(
      await encryptField(key, id, "title", utf8("Письмо")),
    ),
    content: toBase64(
      await encryptContent(key, id, { text: "Тайный текст", files: [] }),
    ),
  };
  wipe(key);
  return {
    capsule,
    shares,
    sealed,
    /** Opens with the recipient's key, but holds a wrong value. */
    falseShare: (i: number) => seal(bad[i]),
    seal,
    /** Does not open with any key. */
    damaged: (i: number) => {
      const bytes = Buffer.from(sealed[i], "base64");
      bytes[bytes.length - 1] ^= 1;
      return bytes.toString("base64");
    },
  };
}
