// Local contract fixture, not a backend implementation or security model.
import { randomUUID, randomBytes, timingSafeEqual } from "node:crypto";
import { createRequire } from "node:module";
const requireCrypto = createRequire(
  new URL("../../crypto-core/package.json", import.meta.url),
);
const sodium = requireCrypto("libsodium-wrappers-sumo");
const json = (body, status = 200, headers = {}) =>
  Response.json(body, { status, headers });
const problem = (status, code, extra = {}) =>
  json({ type: "about:blank", title: code, status, code, ...extra }, status, {
    "Content-Type": "application/problem+json",
  });
const maskPhone = (phone) =>
  `${phone.slice(0, 2)} ${phone.slice(2, 5)} *** ** ${phone.slice(-2)}`;
const token = () => randomBytes(32).toString("base64url");
const cookieValue = (cookies, name) =>
  cookies
    .split(";")
    .map((x) => x.trim())
    .find((x) => x.startsWith(name + "="))
    ?.slice(name.length + 1);

const MINI_OWNER = "a3073587-5d12-4b96-94c8-1bfc7ea77879";
/** The bytes of dl/v2/confirmation, written from the crypto-core README, not imported from it. */
const confirmationBytes = (ownerId, personId, c) => {
  const u32 = (n) => {
    const b = Buffer.alloc(4);
    b.writeUInt32BE(n);
    return b;
  };
  const field = (b) => Buffer.concat([u32(b.length), b]);
  const text = (t) => field(Buffer.from(t));
  return Buffer.concat([
    Buffer.from("dl/v2/confirmation\0"),
    ...[ownerId, personId, c.activationId, c.issuedAt].map(text),
    u32(c.items.length),
    ...c.items.flatMap((i) => [
      text(i.capsuleId),
      u32(i.keyVersion),
      text(i.recipientId),
      field(Buffer.from(i.sealedShare, "base64")),
    ]),
  ]);
};
const sameBytes = (a, b) =>
  Buffer.from(a, "base64").equals(Buffer.from(b, "base64"));

export class MockServer {
  miniPublicKey = "";
  miniKeyLost = false;
  miniAccepted = false;
  checkinAnswered = false;
  miniInvitationUsed = false;
  miniChallenge = "";
  miniKeyVerified = false;
  /** Released to the Mini App user, or the shares they hold for others; see miniSetup(). */
  miniCapsule;
  miniTrusted;
  calls = [];
  owners = new Map();
  sessions = new Map();
  capsules = new Map();
  persons = [];
  identities = new Map();
  settings = {
    checkInIntervalDays: 30,
    checkInTime: "10:00",
    timeZone: "Asia/Almaty",
    channels: ["TELEGRAM"],
    waitingPeriodDays: 7,
  };
  /** False until the owner saves the settings or commits the first shares: then k is the default, see k(). */
  settingsSaved = false;
  /** Real clock; a test may move it. */
  now = () => Date.now();
  /** Who confirmed and with the shares of which capsules. */
  confirmed = new Map();
  /** Confirmations without a share of every capsule: stored, but they start nothing. */
  uncounted = new Set();
  /** Capsules that a recipient can open after release(). */
  released = new Set();
  // k, rekeyRequired and readinessIssues are computed for every answer, see activationView().
  activation = {
    state: "NOT_ARMED",
    activationId: randomUUID(),
    deliveryFault: false,
  };
  /** Key versions at the last cancellation (FR-CRY-18). */
  rekeyBaseline = new Map();
  /** Milliseconds before each answer to an upload or a commit, to see the progress in a browser. */
  writeDelay = 0;
  // Newest first; a new account has no events. Not evidence of an actual message delivery.
  auditEvents = [];
  failNext = "";
  wrongContentVersion = false;
  async init() {
    await sodium.ready;
    for (const [name, roles] of [
      ["Получатель 1", ["RECIPIENT"]],
      ["Доверенное лицо 1", ["TRUSTED_PERSON"]],
      ["Доверенное лицо 2", ["TRUSTED_PERSON"]],
    ]) {
      const identity = sodium.crypto_sign_keypair();
      const id = randomUUID();
      this.identities.set(id, identity);
      this.persons.push({
        id,
        name,
        roles,
        invitation: "ACCEPTED",
        publicKey: Buffer.from(identity.publicKey).toString("base64"),
        keyStatus: "UNVERIFIED",
      });
    }
    return this;
  }
  fixtures() {
    return Object.fromEntries(
      this.persons
        .filter((p) => p.publicKey)
        .map((p) => {
          const prefix = new TextEncoder().encode("dl/v1/safety-code");
          const publicKey = Buffer.from(p.publicKey, "base64");
          const digest = sodium.crypto_generichash(
            32,
            Buffer.concat([prefix, publicKey]),
            null,
          );
          const digits = (
            new DataView(digest.buffer, digest.byteOffset, 8).getBigUint64(0) %
            10n ** 12n
          )
            .toString()
            .padStart(12, "0");
          return [
            p.id,
            `${digits.slice(0, 4)} ${digits.slice(4, 8)} ${digits.slice(8)}`,
          ];
        }),
    );
  }
  expire() {
    this.sessions.clear();
  }
  /**
   * What an activation left for the Mini App user, sealed by the caller to the key of `/mini/me`.
   * capsule: { id, keyVersion, encryptedTitle, content, k, persons: [{ id, sealedShare?, canSend }] }, where
   *   canSend is a VERIFIED key and a current share sealed to it.
   * trusted: { personId, state, activationId, capsules }, where capsules are those of the task and state is
   *   AWAITING_CONFIRMATION, WAITING_PERIOD or RELEASED (then the shares are requested).
   */
  miniSetup({ capsule, trusted, verified = true }) {
    this.miniKeyVerified = verified;
    this.miniAccepted = true;
    this.miniInvitationUsed = true;
    this.miniCapsule = capsule && {
      ...capsule,
      asked: new Set(),
      reports: [],
      calls: [],
    };
    this.miniTrusted = trusted && {
      ...trusted,
      open: trusted.state === "RELEASED",
      sealedToKey: this.miniPublicKey,
    };
  }
  /** Another trusted person answers the request with this share. */
  miniNewShare(personId, sealedShare) {
    const { persons, asked } = this.miniCapsule;
    if (!asked.delete(personId)) throw new Error("This person was not asked");
    persons.find((p) => p.id === personId).sealedShare = sealedShare;
    this.audit({ type: "SHARE_SENT", personId });
  }
  /** As InvalidShares.report of the server, in the same order. */
  miniReport(capsule, reported) {
    const now = this.now();
    const limited = (ms) => {
      const response = problem(429, "RATE_LIMITED");
      response.headers.set("Retry-After", String(Math.ceil(ms / 1000)));
      return response;
    };
    capsule.calls = capsule.calls.filter((at) => at > now - 3600000);
    if (capsule.calls.length >= 20)
      return limited(capsule.calls[0] + 3600000 - now);
    capsule.calls.push(now);
    if (!this.miniKeyVerified) return problem(409, "KEY_NOT_VERIFIED");
    const sent = capsule.persons.filter((p) => p.sealedShare);
    const bad = new Set();
    for (const value of reported) {
      const senders = sent.filter((p) => sameBytes(p.sealedShare, value));
      if (!senders.length) return problem(409, "SHARES_CHANGED");
      senders.forEach((p) => bad.add(p));
    }
    const askable = capsule.persons.filter(
      (p) =>
        p.canSend && (!p.sealedShare || bad.has(p) || capsule.asked.has(p.id)),
    );
    const usable = sent.filter(
      (p) => !askable.includes(p) && (bad.size === sent.length || !bad.has(p)),
    );
    if (!askable.length || askable.length + usable.length < capsule.k)
      return json({ outcome: "NOT_ENOUGH_PERSONS" });
    capsule.reports = capsule.reports.filter((at) => at > now - 30 * 86400000);
    if (capsule.reports.length >= 5) return problem(409, "REPORT_LIMIT");
    const left = (capsule.reports.at(-1) ?? -Infinity) + 86400000 - now;
    if (left > 0) return limited(left);
    capsule.reports.push(now);
    askable.forEach((p) => capsule.asked.add(p.id));
    this.audit({ type: "SHARES_REQUESTED", capsuleId: capsule.id });
    return json({ outcome: "REQUESTED" });
  }
  /** The task of the Mini App user as a trusted person, or the refusal. */
  miniTask() {
    const t = this.miniTrusted;
    if (!t) return problem(404, "NOT_FOUND");
    if (t.state !== "AWAITING_CONFIRMATION" && !t.open)
      return problem(409, "NOT_AWAITING_CONFIRMATION");
    if (this.miniKeyLost) return problem(409, "KEY_LOST");
    if (t.sealedToKey !== this.miniPublicKey) return problem(404, "NOT_FOUND");
    return {
      ownerId: MINI_OWNER,
      activationId: t.activationId,
      trustedPersonId: t.personId,
      capsules: t.capsules,
      blockedRecipients: [],
      ...(t.state === "RELEASED" ? { afterRelease: true } : {}),
    };
  }
  miniWithdraw(activationId) {
    const t = this.miniTrusted;
    if (!t) return problem(404, "NOT_FOUND");
    if (activationId !== t.activationId)
      return problem(409, "STALE_ACTIVATION");
    if (t.state !== "AWAITING_CONFIRMATION")
      return problem(409, "WAITING_PERIOD");
    if (t.confirmed) this.audit({ type: "WITHDRAWN", personId: t.personId });
    t.confirmed = false;
    return new Response(null, { status: 204 });
  }
  miniSubmit(body) {
    const task = this.miniTask();
    if (task instanceof Response) return task;
    if (body?.activationId !== task.activationId)
      return problem(409, "STALE_ACTIVATION");
    const pair = (c, r, version) => [c, r, version].join("/");
    const expected = task.capsules.flatMap((c) =>
      c.recipients.map((r) => pair(c.capsuleId, r.recipientId, c.keyVersion)),
    );
    const items = body.items.map((i) =>
      pair(i.capsuleId, i.recipientId, i.keyVersion),
    );
    if (expected.sort().join() !== items.sort().join())
      return problem(422, "ITEMS_MISMATCH");
    if (!(Math.abs(Date.parse(body.issuedAt) - this.now()) <= 600000))
      return problem(422, "ISSUED_AT_OUT_OF_RANGE");
    let valid = false;
    try {
      valid = sodium.crypto_sign_verify_detached(
        Buffer.from(body.signature, "base64"),
        confirmationBytes(MINI_OWNER, task.trustedPersonId, body),
        Buffer.from(this.miniPublicKey, "base64"),
      );
    } catch {}
    if (!valid) return problem(422, "SIGNATURE_INVALID");
    this.miniTrusted.open = false;
    this.miniTrusted.confirmed ||= !task.afterRelease;
    this.audit({
      type: task.afterRelease ? "SHARE_SENT" : "CONFIRMED",
      personId: task.trustedPersonId,
    });
    return new Response(null, { status: 202 });
  }
  /** As Release.status of the server. */
  miniRole() {
    const t = this.miniTrusted;
    const task = t && this.miniTask();
    const status =
      t?.confirmed && t.state !== "RELEASED"
        ? "CONFIRMED"
        : t?.state === "AWAITING_CONFIRMATION"
          ? "CONFIRMATION_REQUESTED"
          : task && !(task instanceof Response)
            ? "SHARE_REQUESTED"
            : this.miniCapsule
              ? "CAPSULES_AVAILABLE"
              : "ACCEPTED";
    return {
      ownerId: MINI_OWNER,
      ownerName: "Тестовый владелец",
      roles: [
        ...(t && !this.miniCapsule ? [] : ["RECIPIENT"]),
        ...(t ? ["TRUSTED_PERSON"] : []),
      ],
      status,
    };
  }
  /** Every invited person accepts with a new key. */
  acceptAll() {
    for (const p of this.persons.filter((p) => p.invitation === "SENT")) {
      const identity = sodium.crypto_sign_keypair();
      this.identities.set(p.id, identity);
      p.invitation = "ACCEPTED";
      p.keyStatus = "UNVERIFIED";
      p.publicKey = Buffer.from(identity.publicKey).toString("base64");
    }
  }
  audit(event) {
    this.auditEvents.unshift({ at: new Date().toISOString(), ...event });
  }
  moveTo(state) {
    this.audit({
      type: "STATE_CHANGED",
      from: this.activation.state,
      to: state,
    });
    this.activation.state = state;
    if (state !== "WAITING_PERIOD") delete this.activation.startedBy;
  }
  verifiedTrustees() {
    return this.persons.filter(
      (p) =>
        p.roles.includes("TRUSTED_PERSON") &&
        p.invitation === "ACCEPTED" &&
        p.keyStatus === "VERIFIED",
    );
  }
  /** The recipients whom shares of this capsule must name: exactly those with VERIFIED keys. */
  namedRecipients(c) {
    return this.persons.filter(
      (p) =>
        c.meta.recipientIds.includes(p.id) &&
        p.roles.includes("RECIPIENT") &&
        p.invitation === "ACCEPTED" &&
        p.keyStatus === "VERIFIED",
    );
  }
  namesExactly(recipients, c) {
    const expected = this.namedRecipients(c);
    return (
      recipients.length === expected.length &&
      expected.every((p) =>
        recipients.some(
          (r) => r.recipientId === p.id && r.publicKey === p.publicKey,
        ),
      )
    );
  }
  /** Declined, or the name was deleted: such an entry takes no place in the limits and in k. */
  gone(p) {
    return p.invitation === "DECLINED" || !p.name;
  }
  /** The person declines; the name and the phone are deleted (FR-INV-08). */
  decline(personId) {
    this.forget(personId, "DECLINED");
  }
  /** Nobody answered within 14 days: the same data is deleted. */
  expireInvitation(personId) {
    this.forget(personId, "EXPIRED");
  }
  forget(personId, invitation) {
    const p = this.persons.find((p) => p.id === personId);
    p.invitation = invitation;
    p.keyStatus = "NONE";
    delete p.name;
    delete p.phoneMasked;
    delete p.publicKey;
  }
  trustedPersonCount() {
    return this.persons.filter(
      (p) => p.roles.includes("TRUSTED_PERSON") && !this.gone(p),
    ).length;
  }
  /** FR-ACT-04: 1 while the owner has one trusted person, otherwise 2; fixed by the first commit of shares. */
  k() {
    if (this.settingsSaved) return this.settings.k;
    return this.trustedPersonCount() === 1 ? 1 : 2;
  }
  trustedPersonsFull() {
    return this.trustedPersonCount() >= 5;
  }
  committed() {
    return [...this.capsules.values()].filter((c) => c.shares);
  }
  /** The largest k of the settings and the stored shares: fewer confirmations could open nothing. */
  confirmationsNeeded() {
    return Math.max(this.k(), ...this.committed().map((c) => c.shares.k));
  }
  holdsShare(p, c) {
    return !!p.publicKey && c.sealedTo.get(p.id) === p.publicKey;
  }
  /** Trusted persons with a VERIFIED key and a current share of every capsule. */
  canConfirm() {
    return this.verifiedTrustees().filter((p) =>
      this.committed().every((c) => this.holdsShare(p, c)),
    );
  }
  /** A trusted person reports the event: missed check-ins are not needed (FR-ACT-17). */
  report(personId) {
    if (this.activation.state === "AWAITING_CONFIRMATION") return;
    if (!["ACTIVE", "CHECK_IN_PENDING"].includes(this.activation.state))
      throw new Error("Nothing to report now");
    if (!this.canConfirm().some((p) => p.id === personId))
      throw new Error("This person cannot confirm");
    this.audit({ type: "REPORTED", personId });
    this.moveTo("AWAITING_CONFIRMATION");
    this.activation.startedBy = "REPORT";
  }
  confirmations() {
    return this.confirmed.size - this.uncounted.size;
  }
  confirm(personId) {
    const p = this.verifiedTrustees().find((p) => p.id === personId);
    if (
      !p ||
      !["AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(
        this.activation.state,
      )
    )
      throw new Error("This person cannot confirm now");
    const shares = this.committed()
      .filter((c) => this.holdsShare(p, c))
      .map((c) => c.meta.id);
    if (!shares.length) throw new Error("This person has no share");
    if (this.canConfirm().includes(p)) this.uncounted.delete(p.id);
    else this.uncounted.add(p.id);
    this.confirmed.set(p.id, shares);
    this.audit({ type: "CONFIRMED", personId });
    if (
      this.activation.state === "AWAITING_CONFIRMATION" &&
      this.confirmations() >= this.confirmationsNeeded()
    )
      this.moveTo("WAITING_PERIOD");
  }
  /** Every capsule needs the k of its own shares. */
  release() {
    if (this.activation.state !== "WAITING_PERIOD")
      throw new Error("Nothing to release");
    this.moveTo("RELEASED");
    for (const c of this.committed()) {
      const shares = [...this.confirmed.values()].filter((ids) =>
        ids.includes(c.meta.id),
      ).length;
      if (shares < c.shares.k) continue;
      this.released.add(c.meta.id);
      this.audit({ type: "CAPSULE_AVAILABLE", capsuleId: c.meta.id });
    }
  }
  /** An upload that was not committed is deleted after 24 hours. */
  pendingOf(c) {
    if (c.pending && Date.parse(c.pending.expiresAt) <= this.now())
      delete c.pending;
    return c.pending;
  }
  /** Changes with every commit, also with two in the same millisecond. */
  stamp() {
    this.lastStamp = Math.max(this.now(), (this.lastStamp ?? 0) + 1);
    return new Date(this.lastStamp).toISOString();
  }
  ownCapsules(owner) {
    return [...this.capsules.values()].filter(
      (c) => c.ownerId === owner.ownerId,
    );
  }
  /** Current shares: this version, this k, exactly the VERIFIED persons and recipients with the same keys. */
  sharesReady(c) {
    const trustees = this.verifiedTrustees();
    return (
      c.meta.keyVersion > 0 &&
      c.shares?.keyVersion === c.meta.keyVersion &&
      c.shares.k === this.k() &&
      c.shares.shares.length === trustees.length &&
      trustees.every((p) => c.sealedTo?.get(p.id) === p.publicKey) &&
      this.namesExactly(c.shares.recipients, c)
    );
  }
  capsuleView(c) {
    return {
      ...c.meta,
      sharesReady: this.sharesReady(c),
      uploadPending: !!this.pendingOf(c),
    };
  }
  rekeyRequired(owner) {
    return this.ownCapsules(owner).some(
      (c) => c.meta.keyVersion <= (this.rekeyBaseline.get(c.meta.id) ?? -1),
    );
  }
  readiness(owner) {
    const issues = [];
    const capsules = this.ownCapsules(owner);
    if (this.rekeyRequired(owner)) issues.push({ code: "REKEY_REQUIRED" });
    if (!capsules.length) issues.push({ code: "NO_CAPSULES" });
    const recipients = new Set();
    for (const c of capsules) {
      const capsuleId = c.meta.id;
      if (this.pendingOf(c)) issues.push({ code: "UPLOAD_PENDING", capsuleId });
      if (c.meta.keyVersion === 0)
        issues.push({ code: "SHARES_MISSING", capsuleId });
      else if (!this.sharesReady(c))
        issues.push({ code: "SHARES_OUTDATED", capsuleId });
      c.meta.recipientIds.forEach((id) => recipients.add(id));
    }
    if (this.canConfirm().length < this.confirmationsNeeded())
      issues.push({ code: "NOT_ENOUGH_TRUSTED_PERSONS" });
    for (const personId of recipients) {
      const p = this.persons.find((p) => p.id === personId);
      if (p?.invitation !== "ACCEPTED")
        issues.push({ code: "INVITATION_NOT_ACCEPTED", personId });
      else if (p.keyStatus === "LOST")
        issues.push({ code: "KEY_LOST", personId });
      else if (p.keyStatus !== "VERIFIED")
        issues.push({ code: "KEY_NOT_VERIFIED", personId });
    }
    for (const channel of this.settings.channels)
      if (!(channel === "SMS" ? owner.phoneMasked : owner.telegramLinked))
        issues.push({ code: "CHANNEL_NOT_LINKED", channel });
    return issues;
  }
  activationView(owner) {
    return {
      ...this.activation,
      k: this.confirmationsNeeded(),
      confirmations: this.confirmations(),
      rekeyRequired: this.rekeyRequired(owner),
      readinessIssues: this.readiness(owner),
    };
  }
  /** ACTIVE needs enough trusted persons who can confirm; otherwise the system stops the checks. */
  trustChanged(owner) {
    if (
      this.activation.state === "ACTIVE" &&
      this.canConfirm().length < this.confirmationsNeeded()
    ) {
      this.moveTo("NOT_ARMED");
      this.audit({ type: "NOTICE_SENT", channel: "EMAIL" });
      if (owner?.telegramLinked)
        this.audit({
          type: "NOTICE_SENT",
          channel: "TELEGRAM",
          result: "ACCEPTED",
        });
    }
  }
  changesRefused() {
    if (
      ["CHECK_IN_PENDING", "AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(
        this.activation.state,
      )
    )
      return problem(409, "ACTIVATION_IN_PROGRESS");
    if (this.activation.state === "RELEASED") return problem(409, "RELEASED");
  }
  fetch = async (input, init = {}) => {
    const url = new URL(String(input), "http://127.0.0.1");
    const path = url.pathname.replace(/^\/api\/v1/, "");
    const method = init.method || "GET";
    const headers = new Headers(init.headers);
    let body;
    if (init.body instanceof Blob)
      body = new Uint8Array(await init.body.arrayBuffer());
    else if (typeof init.body === "string") {
      try {
        body = JSON.parse(init.body);
      } catch {
        return problem(422, "INVALID");
      }
    } else if (init.body) body = new Uint8Array(init.body);
    this.calls.push({
      path,
      method,
      headers: Object.fromEntries(headers),
      body,
    });
    if (url.pathname === "/__mock__/fixtures") return json(this.fixtures());
    if (url.pathname === "/__mock__/expire" && method === "POST") {
      this.expire();
      return new Response(null, { status: 204 });
    }
    // Switches for a manual or automated check in the browser.
    if (url.pathname === "/__mock__/process" && method === "POST") {
      if (body?.state) this.moveTo(body.state);
      if (body?.acceptAll) this.acceptAll();
      if (body?.trustChanged) this.trustChanged();
      if (body?.confirm)
        this.confirm(
          this.canConfirm().find((p) => !this.confirmed.has(p.id))?.id,
        );
      if (body?.release) this.release();
      if (body?.failNext !== undefined) this.failNext = body.failNext;
      if (body?.writeDelay !== undefined) this.writeDelay = body.writeDelay;
      return new Response(null, { status: 204 });
    }
    if (url.pathname === "/__mock__/mini" && method === "POST") {
      if (body.newShare)
        this.miniNewShare(body.newShare.personId, body.newShare.sealedShare);
      else this.miniSetup(body);
      return new Response(null, { status: 204 });
    }
    if (path === "/health")
      return json({ status: "UP", version: "local-contract-fixture" });
    if (path === "/auth/register" && method === "POST") {
      if (
        !body.email?.endsWith(".test") ||
        !body.ownerId ||
        !body.recoveryAuthKey
      )
        return problem(422, "INVALID");
      if (this.owners.has(body.email)) return problem(409, "EMAIL_TAKEN");
      this.owners.set(body.email, { ...body });
      return new Response(null, { status: 201 });
    }
    if (path === "/auth/prelogin" && method === "POST")
      return json(
        this.owners.get(body.email)?.kdf || {
          algorithm: "argon2id13",
          opsLimit: 3,
          memLimitBytes: 67108864,
          salt: Buffer.alloc(16).toString("base64"),
        },
      );
    if (path === "/auth/login" && method === "POST") {
      const owner = this.owners.get(body.email);
      if (
        !owner ||
        typeof body.authKey !== "string" ||
        body.authKey.length !== owner.authKey.length ||
        !timingSafeEqual(Buffer.from(body.authKey), Buffer.from(owner.authKey))
      )
        return problem(401, "UNAUTHENTICATED");
      const sid = token(),
        csrf = token();
      this.sessions.set(sid, { owner, csrf });
      const response = json(this.ownerSession(owner));
      response.headers.append(
        "Set-Cookie",
        `DL_SESSION=${sid}; Path=/; HttpOnly; SameSite=Strict`,
      );
      response.headers.append(
        "Set-Cookie",
        `DL_CSRF=${csrf}; Path=/; SameSite=Strict`,
      );
      return response;
    }
    if (path === "/auth/recovery/start" && method === "POST") {
      const owner = this.owners.get(body?.email);
      // Same shape for an unknown address, as the contract requires.
      return json(
        owner
          ? {
              ownerId: owner.ownerId,
              encryptedAccountKeyByRecoveryKey:
                owner.encryptedAccountKeyByRecoveryKey,
            }
          : {
              ownerId: randomUUID(),
              encryptedAccountKeyByRecoveryKey:
                randomBytes(61).toString("base64"),
            },
      );
    }
    if (path === "/auth/recovery/complete" && method === "POST") {
      const owner = this.owners.get(body?.email);
      if (!owner || body.recoveryAuthKey !== owner.recoveryAuthKey)
        return problem(401, "UNAUTHENTICATED");
      Object.assign(owner, {
        kdf: body.kdf,
        authKey: body.authKey,
        encryptedAccountKey: body.encryptedAccountKey,
      });
      for (const [sid, s] of this.sessions)
        if (s.owner === owner) this.sessions.delete(sid);
      return new Response(null, { status: 204 });
    }
    if (path.startsWith("/mini/")) {
      if (
        headers.get("X-Telegram-Init-Data") !== "fixture&start_param=inv_token"
      )
        return problem(401, "MOCK_LAUNCH_REQUIRED");
      const me = () => ({
        keyStatus: this.miniKeyLost
          ? "LOST"
          : this.miniPublicKey
            ? this.miniKeyVerified
              ? "VERIFIED"
              : "UNVERIFIED"
            : "NONE",
        publicKey: this.miniKeyLost
          ? undefined
          : this.miniPublicKey || undefined,
        roles: this.miniAccepted ? [this.miniRole()] : [],
      });
      if (path === "/mini/me") return json(me());
      if (path === "/mini/invitations/token" && method === "GET")
        return this.miniInvitationUsed
          ? problem(410, "USED")
          : json({
              ownerName: "Тестовый владелец",
              roles: ["RECIPIENT"],
              phoneVerified: true,
              expiresAt: "2027-01-01T00:00:00Z",
            });
      if (path === "/mini/invitations/token/accept" && method === "POST") {
        if (this.miniInvitationUsed) return problem(410, "USED");
        if (
          body?.consent !== true ||
          typeof body.publicKey !== "string" ||
          Buffer.from(body.publicKey, "base64").length !== 32
        )
          return problem(422, "INVALID");
        this.miniPublicKey = body.publicKey;
        this.miniAccepted = true;
        this.miniInvitationUsed = true;
        return json(me());
      }
      if (path === "/mini/invitations/token/decline" && method === "POST") {
        this.miniInvitationUsed = true;
        return new Response(null, { status: 204 });
      }
      if (path === "/mini/key/lost" && method === "POST") {
        if (!this.miniPublicKey) return problem(409, "NO_KEY");
        this.miniKeyLost = true;
        this.miniKeyVerified = false;
        this.miniChallenge = "";
        return new Response(null, { status: 204 });
      }
      if (path === "/mini/key" && method === "PUT") {
        if (!this.miniKeyLost) return problem(409, "KEY_NOT_LOST");
        if (
          typeof body.publicKey !== "string" ||
          Buffer.from(body.publicKey, "base64").length !== 32 ||
          body.publicKey === this.miniPublicKey
        )
          return problem(422, "INVALID");
        this.miniPublicKey = body.publicKey;
        this.miniKeyLost = false;
        return json(me());
      }
      if (
        /^\/mini\/owners\/[^/]+\/decline-role$/.test(path) &&
        method === "POST"
      ) {
        this.miniAccepted = false;
        return new Response(null, { status: 204 });
      }
      if (path === "/mini/confirmations/" + MINI_OWNER) {
        if (method === "POST") return this.miniSubmit(body);
        if (method === "DELETE")
          return this.miniWithdraw(url.searchParams.get("activationId"));
        const task = this.miniTask();
        return task instanceof Response ? task : json(task);
      }
      const capsule = this.miniCapsule;
      if (path === "/mini/capsules")
        return json(
          capsule
            ? [
                {
                  id: capsule.id,
                  ownerName: "Тестовый владелец",
                  status: "AVAILABLE",
                  encryptedTitle: capsule.encryptedTitle,
                },
              ]
            : [],
        );
      if (path.startsWith("/mini/capsules/")) {
        const [, , , id, part] = path.split("/");
        if (id !== capsule?.id) return problem(404, "NOT_FOUND");
        if (!part && method === "GET")
          return json({
            id,
            keyVersion: capsule.keyVersion,
            encryptedTitle: capsule.encryptedTitle,
            sealedShares: capsule.persons
              .filter((p) => p.sealedShare)
              .map((p) => p.sealedShare),
          });
        if (part === "content" && method === "GET")
          return new Response(Buffer.from(capsule.content, "base64"), {
            headers: {
              "Content-Type": "application/octet-stream",
              "X-DL-Key-Version": String(capsule.keyVersion),
            },
          });
        if (part === "invalid-shares" && method === "POST") {
          const list = body?.sealedShares;
          if (
            !Array.isArray(list) ||
            !list.length ||
            list.length > 5 ||
            new Set(list).size !== list.length ||
            list.some((s) => typeof s !== "string")
          )
            return problem(422, "INVALID");
          return this.miniReport(capsule, list);
        }
      }
      if (path === "/mini/key-check" && method === "GET") {
        if (!this.miniPublicKey || this.miniKeyLost)
          return problem(409, "NO_KEY");
        this.miniChallenge = Buffer.from(randomBytes(32)).toString("base64");
        return json({
          challenge: this.miniChallenge,
          expiresAt: new Date(Date.now() + 300000).toISOString(),
        });
      }
      if (path === "/mini/key-check" && method === "POST") {
        if (!this.miniChallenge || body?.challenge !== this.miniChallenge)
          return problem(410, "GONE");
        const challenge = this.miniChallenge;
        this.miniChallenge = "";
        const message = Buffer.concat([
          Buffer.from("dl/v1/key-check"),
          Buffer.from([0]),
          Buffer.from(challenge, "base64"),
        ]);
        try {
          if (
            sodium.crypto_sign_verify_detached(
              Buffer.from(body.signature, "base64"),
              message,
              Buffer.from(this.miniPublicKey, "base64"),
            )
          )
            return new Response(null, { status: 204 });
        } catch {}
        return problem(422, "KEY_CHECK_FAILED");
      }
      return problem(404, "MOCK_ROUTE_MISSING");
    }
    if (path.startsWith("/checkins/")) {
      if (!path.startsWith("/checkins/fixture-checkin") || this.checkinAnswered)
        return problem(410, "GONE");
      if (path === "/checkins/fixture-checkin" && method === "GET")
        return json({
          ownerName: "Тестовый владелец",
          stage: "SCHEDULED",
          expiresAt: "2030-01-01T00:00:00Z",
        });
      if (path === "/checkins/fixture-checkin/answer" && method === "POST") {
        this.checkinAnswered = true;
        return json({ nextCheckInAt: "2030-01-31T10:00:00Z" });
      }
      return problem(404, "NOT_FOUND");
    }
    const cookies = headers.get("Cookie") || "";
    const sid = cookieValue(cookies, "DL_SESSION");
    const session = this.sessions.get(sid);
    if (!session) return problem(401, "UNAUTHENTICATED");
    if (
      method !== "GET" &&
      (headers.get("X-DL-CSRF") !== session.csrf ||
        cookieValue(cookies, "DL_CSRF") !== session.csrf)
    )
      return problem(403, "CSRF");
    if (path === "/auth/logout" && method === "POST") {
      this.sessions.delete(sid);
      return new Response(null, { status: 204 });
    }
    if (path === "/auth/session") return json(this.ownerSession(session.owner));
    if (path === "/auth/password" && method === "PUT") {
      if (body?.currentAuthKey !== session.owner.authKey)
        return problem(401, "UNAUTHENTICATED");
      Object.assign(session.owner, {
        kdf: body.kdf,
        authKey: body.authKey,
        encryptedAccountKey: body.encryptedAccountKey,
      });
      for (const [other, s] of this.sessions)
        if (s.owner === session.owner && other !== sid)
          this.sessions.delete(other);
      session.csrf = token();
      const response = new Response(null, { status: 204 });
      response.headers.append(
        "Set-Cookie",
        `DL_CSRF=${session.csrf}; Path=/; SameSite=Strict`,
      );
      return response;
    }
    if (path === "/account" && method === "DELETE") {
      if (body?.authKey !== session.owner.authKey)
        return problem(401, "UNAUTHENTICATED");
      this.owners.delete(session.owner.email);
      for (const [other, s] of this.sessions)
        if (s.owner === session.owner) this.sessions.delete(other);
      return new Response(null, { status: 204 });
    }
    if (path === "/account" && method === "PATCH") {
      if (
        typeof body.name !== "string" ||
        !body.name.trim() ||
        body.name.length > 60 ||
        !/^\p{L}([\p{L}\p{M} .'’-]*[\p{L}\p{M}.])?$/u.test(body.name.trim())
      )
        return problem(422, "INVALID");
      session.owner.name = body.name.trim();
      return json(this.ownerSession(session.owner));
    }
    // Contract, "Conflicts with the activation process".
    if (
      method !== "GET" &&
      (path.startsWith("/persons") ||
        path.startsWith("/capsules") ||
        path === "/activation/settings")
    ) {
      const refused = this.changesRefused();
      if (refused) return refused;
    }
    if (path === "/persons" && method === "GET") return json(this.persons);
    if (path === "/persons" && method === "POST") {
      if (
        !body.name?.trim() ||
        body.name.trim().length > 80 ||
        !/^\+7\d{10}$/.test(body.phone) ||
        !body.roles?.length
      )
        return problem(422, "INVALID", { detail: "Invalid value: name." });
      if (!session.owner.name) return problem(409, "NAME_REQUIRED");
      if (this.persons.some((p) => p.phoneMasked === maskPhone(body.phone)))
        return problem(409, "PERSON_EXISTS");
      if (
        this.persons.length >= 100 ||
        this.persons.filter((p) => !this.gone(p)).length >= 20 ||
        (body.roles.includes("TRUSTED_PERSON") && this.trustedPersonsFull())
      )
        return problem(409, "LIMIT_REACHED");
      const p = {
        id: randomUUID(),
        name: body.name.trim(),
        phoneMasked: maskPhone(body.phone),
        roles: body.roles,
        invitation: "SENT",
        keyStatus: "NONE",
      };
      this.persons.push(p);
      return json(
        {
          personId: p.id,
          botLink: `https://t.me/mura_test_bot?start=inv_${token()}`,
          smsSent: false,
          expiresAt: new Date(Date.now() + 14 * 86400000).toISOString(),
        },
        201,
      );
    }
    const personRoute = path.match(/^\/persons\/([^/]+)(\/resend)?$/);
    if (personRoute && method !== "GET") {
      const p = this.persons.find((p) => p.id === personRoute[1]);
      if (!p) return problem(404, "NOT_FOUND");
      const listed = [...this.capsules.values()].some(
        (c) =>
          c.ownerId === session.owner.ownerId &&
          c.meta.recipientIds.includes(p.id),
      );
      if (personRoute[2] && method === "POST") {
        if (p.invitation === "ACCEPTED")
          return problem(409, "INVITATION_ACCEPTED");
        if (!p.name || p.invitation === "DECLINED")
          return problem(409, "INVITATION_CLOSED");
        p.invitation = "SENT";
        return json(
          {
            personId: p.id,
            botLink: `https://t.me/mura_test_bot?start=inv_${token()}`,
            smsSent: false,
            expiresAt: new Date(Date.now() + 14 * 86400000).toISOString(),
          },
          201,
        );
      }
      if (!personRoute[2] && method === "PATCH") {
        if (
          (body.name !== undefined &&
            (!body.name.trim() || body.name.trim().length > 80)) ||
          (body.roles !== undefined && !body.roles.length)
        )
          return problem(422, "INVALID");
        if (body.roles && !body.roles.includes("RECIPIENT") && listed)
          return problem(409, "RECIPIENT_IN_USE");
        if (
          body.roles?.includes("TRUSTED_PERSON") &&
          !p.roles.includes("TRUSTED_PERSON") &&
          !this.gone(p) &&
          this.trustedPersonsFull()
        )
          return problem(409, "LIMIT_REACHED");
        // A deleted name is not set again.
        if (body.name !== undefined && p.name) p.name = body.name.trim();
        if (body.roles) p.roles = body.roles;
        if (!p.roles.includes("TRUSTED_PERSON"))
          this.committed().forEach((c) => c.sealedTo.delete(p.id));
        this.trustChanged(session.owner);
        return json(p);
      }
      if (!personRoute[2] && method === "DELETE") {
        if (listed) return problem(409, "RECIPIENT_IN_USE");
        this.persons = this.persons.filter((x) => x !== p);
        this.committed().forEach((c) => c.sealedTo.delete(p.id));
        this.trustChanged(session.owner);
        return new Response(null, { status: 204 });
      }
    }
    const verify = path.match(/^\/persons\/([^/]+)\/verify-key$/);
    if (verify && method === "POST") {
      const p = this.persons.find((p) => p.id === verify[1]);
      if (!p) return problem(404, "NOT_FOUND");
      if (
        p.publicKey !== body.publicKey ||
        p.invitation !== "ACCEPTED" ||
        p.keyStatus === "LOST"
      )
        return problem(409, "KEY_CHANGED");
      p.keyStatus = "VERIFIED";
      return new Response(null, { status: 204 });
    }
    if (path === "/activation/settings" && method === "GET")
      return json({ ...this.settings, k: this.k() });
    if (path === "/activation/settings" && method === "PUT") {
      if (
        !Number.isInteger(body.k) ||
        body.k < 1 ||
        body.k > 5 ||
        !body.channels?.length ||
        body.checkInIntervalDays < 1 ||
        body.checkInIntervalDays > 180 ||
        body.waitingPeriodDays < 1 ||
        body.waitingPeriodDays > 60 ||
        !/^\d{2}:\d{2}$/.test(body.checkInTime)
      )
        return problem(422, "INVALID");
      try {
        new Intl.DateTimeFormat("en", { timeZone: body.timeZone });
      } catch {
        return problem(422, "INVALID", { detail: "Invalid value: timeZone." });
      }
      this.settings = { ...body };
      this.settingsSaved = true;
      this.trustChanged(session.owner);
      return json({
        totalSilenceDays: body.checkInIntervalDays + 3 + 1 / 24,
        rekeyRequired: this.rekeyRequired(session.owner),
      });
    }
    if (path === "/activation/history") {
      const limit = Number(url.searchParams.get("limit") ?? 50);
      if (!Number.isInteger(limit) || limit < 1 || limit > 200)
        return problem(422, "INVALID");
      const before = url.searchParams.get("before");
      return json(
        this.auditEvents
          .filter((e) => !before || Date.parse(e.at) < Date.parse(before))
          .slice(0, limit),
      );
    }
    if (path === "/activation") return json(this.activationView(session.owner));
    if (path === "/activation/arm" && method === "POST") {
      if (this.activation.state !== "ACTIVE") {
        const refused = this.changesRefused();
        if (refused) return refused;
        const readinessIssues = this.readiness(session.owner);
        if (readinessIssues.length)
          return problem(409, "NOT_READY", { readinessIssues });
        this.moveTo("ACTIVE");
        this.rekeyBaseline.clear();
      }
      if (this.failNext === "arm-response") {
        this.failNext = "";
        return problem(503, "UNAVAILABLE");
      }
      return json(this.activationView(session.owner));
    }
    if (path === "/activation/cancel" && method === "POST") {
      if (body?.authKey !== session.owner.authKey)
        return problem(401, "UNAUTHENTICATED");
      if (
        !["AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(
          this.activation.state,
        )
      )
        return problem(409, "NOTHING_TO_CANCEL");
      this.moveTo("CANCELLED");
      this.audit({ type: "CANCELLED", channel: "WEB" });
      this.moveTo("ACTIVE");
      this.confirmed.clear();
      this.uncounted.clear();
      this.activation.activationId = randomUUID();
      for (const c of this.ownCapsules(session.owner))
        if (c.meta.keyVersion > 0)
          this.rekeyBaseline.set(c.meta.id, c.meta.keyVersion);
      return json(this.activationView(session.owner));
    }
    if (path === "/account/phone" && method === "PUT") {
      if (!/^\+7\d{10}$/.test(body?.phone ?? ""))
        return problem(422, "INVALID");
      session.owner.pendingPhone = body.phone;
      session.owner.phoneAttempts = 0;
      return json(
        {
          smsSent: true,
          expiresAt: new Date(Date.now() + 600000).toISOString(),
        },
        202,
      );
    }
    if (path === "/account/phone/verify" && method === "POST") {
      if (!session.owner.pendingPhone || session.owner.phoneAttempts >= 5)
        return problem(410, "GONE");
      // The fixture's code is always 123456.
      if (body?.code !== "123456") {
        session.owner.phoneAttempts++;
        return problem(422, "WRONG_CODE");
      }
      session.owner.phoneMasked = maskPhone(session.owner.pendingPhone);
      delete session.owner.pendingPhone;
      return json(this.ownerSession(session.owner));
    }
    if (path === "/activation/check-in" && method === "POST") {
      if (this.activation.state === "NOT_ARMED")
        return problem(409, "NOT_ARMED");
      if (this.activation.state === "RELEASED") return problem(409, "RELEASED");
      if (!["ACTIVE", "CHECK_IN_PENDING"].includes(this.activation.state))
        return problem(409, "CANCEL_REQUIRED");
      this.audit({ type: "CHECK_IN_ANSWERED", channel: "WEB" });
      if (this.activation.state !== "ACTIVE") this.moveTo("ACTIVE");
      return json(this.activationView(session.owner));
    }
    if (path === "/capsules" && method === "GET")
      return json(
        this.ownCapsules(session.owner).map((c) => this.capsuleView(c)),
      );
    if (path === "/capsules" && method === "POST") {
      if (this.capsules.has(body.id)) return problem(409, "CAPSULE_EXISTS");
      if (
        !body.encryptedTitle ||
        !body.ownerWrappedKey ||
        !body.recipientIds?.length ||
        Buffer.from(body.encryptedTitle, "base64").length < 29
      )
        return problem(422, "INVALID");
      if (this.ownCapsules(session.owner).length >= 20)
        return problem(409, "LIMIT_REACHED");
      const meta = {
        ...body,
        keyVersion: 0,
        sharesReady: false,
        uploadPending: false,
        updatedAt: this.stamp(),
      };
      this.capsules.set(body.id, { ownerId: session.owner.ownerId, meta });
      return json(meta, 201);
    }
    const m = path.match(/^\/capsules\/([^/]+)(?:\/(content|shares))?$/);
    if (m) {
      const capsule = this.capsules.get(m[1]);
      if (!capsule || capsule.ownerId !== session.owner.ownerId)
        return problem(404, "NOT_FOUND");
      if (!m[2] && method === "GET") return json(this.capsuleView(capsule));
      if (!m[2] && method === "PATCH") {
        const { meta } = capsule;
        const { encryptedTitle, keyVersion, recipientIds, releaseDelayDays } =
          body;
        if (
          (encryptedTitle !== undefined && keyVersion === undefined) ||
          (releaseDelayDays !== undefined &&
            (!Number.isInteger(releaseDelayDays) ||
              releaseDelayDays < 0 ||
              releaseDelayDays > 365)) ||
          // Who declined may stay, but is not added again.
          (recipientIds !== undefined &&
            (!recipientIds.length ||
              new Set(recipientIds).size !== recipientIds.length ||
              recipientIds.some((id) => {
                const p = this.persons.find((p) => p.id === id);
                return (
                  !p?.roles.includes("RECIPIENT") ||
                  (this.gone(p) && !meta.recipientIds.includes(id))
                );
              })))
        )
          return problem(422, "INVALID");
        if (encryptedTitle !== undefined) {
          if (keyVersion !== meta.keyVersion)
            return problem(409, "STALE_VERSION");
          if (this.pendingOf(capsule)) return problem(409, "UPLOAD_PENDING");
        }
        capsule.meta = {
          ...meta,
          encryptedTitle: encryptedTitle ?? meta.encryptedTitle,
          releaseDelayDays: releaseDelayDays ?? meta.releaseDelayDays,
          recipientIds: recipientIds ?? meta.recipientIds,
          updatedAt: this.stamp(),
        };
        return json(this.capsuleView(capsule));
      }
      if (!m[2] && method === "DELETE") {
        this.capsules.delete(m[1]);
        this.trustChanged(session.owner);
        return new Response(null, { status: 204 });
      }
      if (m[2] && method === "PUT" && this.writeDelay)
        await new Promise((done) => setTimeout(done, this.writeDelay));
      if (m[2] === "content" && method === "PUT") {
        if (this.failNext === "upload") {
          this.failNext = "";
          return problem(503, "UNAVAILABLE");
        }
        const version = Number(headers.get("X-DL-Key-Version"));
        if (version !== capsule.meta.keyVersion + 1)
          return problem(409, "STALE_VERSION");
        if (!(body instanceof Uint8Array) || body.length > 50000029)
          return problem(413, "TOO_LARGE");
        if (body.length < 29) return problem(422, "INVALID");
        const pending = {
          uploadId: randomUUID(),
          keyVersion: version,
          sizeBytes: body.length,
          expiresAt: new Date(this.now() + 86400000).toISOString(),
        };
        capsule.pending = { ...pending, bytes: body };
        capsule.meta.uploadPending = true;
        return json(pending, 201);
      }
      if (m[2] === "shares" && method === "PUT") {
        if (this.failNext === "commit") {
          this.failNext = "";
          return problem(503, "UNAVAILABLE");
        }
        if (
          body.k < 1 ||
          body.n !== body.shares.length ||
          body.k > body.n ||
          body.n > 5 ||
          (body.scheme === "copy") !== (body.k === 1) ||
          !body.encryptedTitle ||
          !body.ownerWrappedKey ||
          !Array.isArray(body.recipients) ||
          new Set(body.shares.map((s) => s.trustedPersonId)).size !== body.n
        )
          return problem(422, "INVALID");
        const current = capsule.meta.keyVersion;
        if (body.uploadId !== undefined) {
          if (body.keyVersion !== current + 1)
            return problem(409, "STALE_VERSION");
          if (this.pendingOf(capsule)?.uploadId !== body.uploadId)
            return problem(409, "STALE_UPLOAD");
        } else {
          // Re-split of the current key.
          if (body.keyVersion === current + 1) return problem(422, "INVALID");
          if (body.keyVersion !== current) return problem(409, "STALE_VERSION");
          if (this.rekeyRequired(session.owner))
            return problem(409, "REKEY_REQUIRED");
        }
        const trustees = this.verifiedTrustees();
        const holders = body.shares.map((s) =>
          this.persons.find(
            (p) =>
              p.id === s.trustedPersonId && p.roles.includes("TRUSTED_PERSON"),
          ),
        );
        if (body.k !== this.k() || holders.includes(undefined))
          return problem(409, "SHARES_MISMATCH");
        if (holders.some((p) => !trustees.includes(p)))
          return problem(409, "KEY_NOT_VERIFIED");
        if (
          holders.length !== trustees.length ||
          !this.namesExactly(body.recipients, capsule)
        )
          return problem(409, "SHARES_MISMATCH");
        if (body.uploadId !== undefined) {
          capsule.content = capsule.pending.bytes;
          delete capsule.pending;
        }
        this.settings.k = this.k();
        this.settingsSaved = true;
        capsule.shares = body;
        capsule.sealedTo = new Map(trustees.map((p) => [p.id, p.publicKey]));
        capsule.meta = {
          ...capsule.meta,
          encryptedTitle: body.encryptedTitle,
          ownerWrappedKey: body.ownerWrappedKey,
          keyVersion: body.keyVersion,
          sizeBytes: capsule.content.length,
          sharesReady: true,
          uploadPending: false,
          updatedAt: this.stamp(),
        };
        this.trustChanged(session.owner);
        if (this.failNext === "commit-response") {
          this.failNext = "";
          return problem(503, "UNAVAILABLE");
        }
        return new Response(null, { status: 204 });
      }
      if (m[2] === "content" && method === "GET") {
        if (!capsule.content) return problem(404, "NOT_FOUND");
        return new Response(capsule.content, {
          headers: {
            "Content-Type": "application/octet-stream",
            "X-DL-Key-Version": String(
              capsule.meta.keyVersion + (this.wrongContentVersion ? 1 : 0),
            ),
          },
        });
      }
    }
    return problem(404, "NOT_FOUND");
  };
  ownerSession(owner) {
    const {
      ownerId,
      email,
      kdf,
      publicKey,
      encryptedAccountKey,
      encryptedPrivateKey,
      language,
    } = owner;
    return {
      ownerId,
      email,
      kdf,
      publicKey,
      encryptedAccountKey,
      encryptedPrivateKey,
      language: language || "ru",
      name: owner.name,
      phoneMasked: owner.phoneMasked,
      telegramLinked: !!owner.telegramLinked,
      totpEnabled: false,
    };
  }
}

export function mockPlugin() {
  return {
    name: "mura-local-contract-fixture",
    async configureServer(server) {
      const mock = await new MockServer().init();
      server.middlewares.use(async (req, res, next) => {
        if (!req.url?.startsWith("/api/") && !req.url?.startsWith("/__mock__/"))
          return next();
        try {
          const chunks = [];
          for await (const chunk of req) chunks.push(chunk);
          const bytes = Buffer.concat(chunks);
          const headers = new Headers();
          for (const [k, v] of Object.entries(req.headers))
            if (v) headers.set(k, Array.isArray(v) ? v.join(",") : v);
          const body = bytes.length
            ? headers.get("content-type")?.includes("application/json")
              ? bytes.toString()
              : bytes
            : undefined;
          const response = await mock.fetch(req.url, {
            method: req.method,
            headers,
            body,
          });
          res.statusCode = response.status;
          response.headers.forEach((v, k) => {
            if (k !== "set-cookie") res.setHeader(k, v);
          });
          const cookies = response.headers.getSetCookie();
          if (cookies.length) res.setHeader("Set-Cookie", cookies);
          res.end(Buffer.from(await response.arrayBuffer()));
        } catch {
          res.statusCode = 500;
          res.setHeader("Content-Type", "application/problem+json");
          res.end(JSON.stringify({ status: 500, code: "MOCK_ERROR" }));
        }
      });
    },
  };
}
