import { OwnerApi, ApiError } from "./owner-api";
import type { components } from "./api.generated";
export class CheckInClient {
  constructor(
    private token: string,
    private api = new OwnerApi(),
  ) {}
  private path() {
    if (!/^[A-Za-z0-9_-]{1,256}$/.test(this.token))
      throw new ApiError(0, "BAD_LINK");
    return "/checkins/" + encodeURIComponent(this.token);
  }
  load() {
    return this.api.request<components["schemas"]["CheckInPage"]>(this.path());
  }
  answer() {
    return this.api.request<components["schemas"]["CheckInAnswer"]>(
      this.path() + "/answer",
      "POST",
    );
  }
}
