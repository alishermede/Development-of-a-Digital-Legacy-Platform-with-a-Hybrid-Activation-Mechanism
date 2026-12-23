import { ApiError, type OwnerApi, type OwnerSession } from "./owner-api";

type RestoredSession =
  | { state: "active"; session: OwnerSession }
  | { state: "anonymous" }
  | { state: "unavailable" };

/** A failed connection is not evidence that the user has signed out. */
export async function restoreOwnerSession(
  api: Pick<OwnerApi, "session">,
): Promise<RestoredSession> {
  try {
    return { state: "active", session: await api.session() };
  } catch (error) {
    return error instanceof ApiError && error.status === 401
      ? { state: "anonymous" }
      : { state: "unavailable" };
  }
}
