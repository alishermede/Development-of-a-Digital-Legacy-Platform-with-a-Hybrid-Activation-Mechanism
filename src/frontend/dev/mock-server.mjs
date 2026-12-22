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

export class MockServer {
  miniPublicKey = "";
  miniKeyLost = false;
  miniAccepted = false;
  checkinAnswered = false;
  miniInvitationUsed = false;
  miniChallenge = "";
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
    k: 2,
    waitingPeriodDays: 7,
  };
  activation = {
    state: "NOT_ARMED",
    k: 2,
    confirmations: 0,
    deliveryFault: false,
    rekeyRequired: false,
    readinessIssues: [{ code: "NO_CAPSULES" }],
  };
  // A display fixture for the event list, not evidence of an actual activation or message delivery.
  auditEvents = [{ at: new Date().toISOString(), type: "STATE_CHANGED" }];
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
            ? "UNVERIFIED"
            : "NONE",
        publicKey: this.miniKeyLost
          ? undefined
          : this.miniPublicKey || undefined,
        roles: this.miniAccepted
          ? [
              {
                ownerId: "a3073587-5d12-4b96-94c8-1bfc7ea77879",
                ownerName: "Тестовый владелец",
                roles: ["RECIPIENT"],
                status: "ACCEPTED",
              },
            ]
          : [],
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
      if (path === "/mini/capsules") return json([]);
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
          return problem(410, "CHALLENGE_USED");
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
        return problem(422, "SIGNATURE");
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
        if (body.name !== undefined) p.name = body.name.trim();
        if (body.roles) p.roles = body.roles;
        return json(p);
      }
      if (!personRoute[2] && method === "DELETE") {
        if (listed) return problem(409, "RECIPIENT_IN_USE");
        this.persons = this.persons.filter((x) => x !== p);
        return new Response(null, { status: 204 });
      }
    }
    const verify = path.match(/^\/persons\/([^/]+)\/verify-key$/);
    if (verify && method === "POST") {
      const p = this.persons.find((p) => p.id === verify[1]);
      if (!p || p.publicKey !== body.publicKey || p.invitation !== "ACCEPTED")
        return problem(409, "KEY_NOT_VERIFIED");
      p.keyStatus = "VERIFIED";
      return new Response(null, { status: 204 });
    }
    if (path === "/activation/settings" && method === "GET")
      return json(this.settings);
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
      this.activation.k = body.k;
      return json({
        totalSilenceDays: body.checkInIntervalDays + 3 + 1 / 24,
        rekeyRequired: false,
      });
    }
    if (path === "/activation/history") return json(this.auditEvents);
    if (path === "/activation") return json(this.activation);
    if (path === "/activation/arm" && method === "POST") {
      if (this.activation.readinessIssues.length)
        return problem(409, "NOT_READY", {
          readinessIssues: this.activation.readinessIssues,
        });
      this.activation.state = "ACTIVE";
      return json(this.activation);
    }
    if (path === "/activation/cancel" && method === "POST") {
      if (body?.authKey !== session.owner.authKey)
        return problem(401, "UNAUTHENTICATED");
      return problem(409, "NOTHING_TO_CANCEL");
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
      if (this.activation.state !== "CHECK_IN_PENDING")
        return problem(409, "INVALID_STATE");
      this.activation.state = "ACTIVE";
      return json(this.activation);
    }
    if (path === "/capsules" && method === "GET")
      return json(
        [...this.capsules.values()]
          .filter((c) => c.ownerId === session.owner.ownerId)
          .map((c) => c.meta),
      );
    if (path === "/capsules" && method === "POST") {
      if (this.capsules.has(body.id)) return problem(409, "CONFLICT");
      if (
        !body.encryptedTitle ||
        !body.ownerWrappedKey ||
        !body.recipientIds?.length
      )
        return problem(422, "INVALID");
      const meta = {
        ...body,
        keyVersion: 0,
        sharesReady: false,
        uploadPending: false,
      };
      this.capsules.set(body.id, { ownerId: session.owner.ownerId, meta });
      return json(meta, 201);
    }
    const m = path.match(/^\/capsules\/([^/]+)(?:\/(content|shares))?$/);
    if (m) {
      const capsule = this.capsules.get(m[1]);
      if (!capsule || capsule.ownerId !== session.owner.ownerId)
        return problem(404, "NOT_FOUND");
      if (!m[2] && method === "GET") return json(capsule.meta);
      if (!m[2] && method === "DELETE") {
        this.capsules.delete(m[1]);
        return new Response(null, { status: 204 });
      }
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
        const pending = {
          uploadId: randomUUID(),
          keyVersion: version,
          sizeBytes: body.length,
          expiresAt: new Date(Date.now() + 86400000).toISOString(),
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
        if (body.keyVersion !== capsule.meta.keyVersion + 1)
          return problem(409, "STALE_VERSION");
        if (!capsule.pending || body.uploadId !== capsule.pending.uploadId)
          return problem(409, "STALE_UPLOAD");
        if (
          body.k !== this.settings.k ||
          body.n !== body.shares.length ||
          body.k > body.n ||
          body.n > 5 ||
          new Set(body.shares.map((s) => s.trustedPersonId)).size !== body.n
        )
          return problem(422, "INVALID");
        if (
          body.shares.some(
            (s) =>
              !this.persons.find(
                (p) =>
                  p.id === s.trustedPersonId &&
                  p.roles.includes("TRUSTED_PERSON") &&
                  p.keyStatus === "VERIFIED",
              ),
          )
        )
          return problem(409, "KEY_NOT_VERIFIED");
        capsule.content = capsule.pending.bytes;
        capsule.shares = body;
        delete capsule.pending;
        capsule.meta = {
          ...capsule.meta,
          encryptedTitle: body.encryptedTitle,
          ownerWrappedKey: body.ownerWrappedKey,
          keyVersion: body.keyVersion,
          sizeBytes: capsule.content.length,
          sharesReady: true,
          uploadPending: false,
        };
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
