import { policyReady, releaseDelayErrors } from "./domain";
import { describe, expect, it } from "vitest";
import {
  cancelRelease,
  initialPolicy,
  policyErrors,
  seedCapsules,
} from "./domain";
describe("configuration gates", () => {
  it("rejects a threshold above the selected trustee count", () =>
    expect(policyErrors({ ...initialPolicy, threshold: 4 }, 2)).toHaveLength(
      1,
    ));
  it("rejects unavailable check-in channels and invalid limits", () =>
    expect(
      policyErrors(
        {
          ...initialPolicy,
          telegram: false,
          sms: false,
          interval: 0,
          waiting: 61,
        },
        3,
      ),
    ).toHaveLength(3));
  it("accepts boundary values with enough trustees", () =>
    expect(
      policyErrors(
        {
          ...initialPolicy,
          interval: 180,
          waiting: 60,
          threshold: 5,
          trustedCount: 5,
        },
        5,
      ),
    ).toEqual([]));
});
describe("owner cancellation UI model", () => {
  it.each(["waiting", "paused"] as const)(
    "cancels %s without mutating the original",
    (phase) => {
      const c = { ...seedCapsules[0], phase };
      expect(cancelRelease(c).phase).toBe("active");
      expect(c.phase).toBe(phase);
    },
  );
  it("rejects cancellation when no release is pending", () =>
    expect(() => cancelRelease(seedCapsules[0])).toThrow());
});

it("supports one trustee and the 30-day default", () => {
  expect(
    policyErrors({ ...initialPolicy, trustedCount: 1, threshold: 1 }, 1),
  ).toEqual([]);
  expect(
    policyErrors({ ...initialPolicy, trustedCount: 1, threshold: 0 }, 1),
  ).not.toEqual([]);
  expect(initialPolicy.interval).toBe(30);
});

it("allows pending invitations in settings but does not arm", () => {
  const p = { ...initialPolicy, threshold: 3 };
  expect(policyErrors(p, 2)).toEqual([]);
  expect(policyReady(p, 2)).toBe(false);
  expect(policyReady(p, 3)).toBe(true);
});
it("bounds capsule delay independently from account policy", () => {
  expect(releaseDelayErrors(365)).toEqual([]);
  expect(releaseDelayErrors(-1)).not.toEqual([]);
  expect(releaseDelayErrors(366)).not.toEqual([]);
});
