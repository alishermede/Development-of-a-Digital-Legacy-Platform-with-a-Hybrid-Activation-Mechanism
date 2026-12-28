import type { CabinetApi } from "./cabinet-api";
import type { components } from "./api.generated";
export type AuditEvent = components["schemas"]["AuditEvent"];

/** Read-only refresh: history and the workspace belong to the same UI refresh. */
export async function loadWorkspace(
  client: CabinetApi,
  includeHistory: boolean,
) {
  const [workspace, events] = await Promise.all([
    client.load(),
    includeHistory
      ? client.api.request<AuditEvent[]>("/activation/history?limit=50")
      : Promise.resolve(undefined),
  ]);
  return { workspace, events };
}
