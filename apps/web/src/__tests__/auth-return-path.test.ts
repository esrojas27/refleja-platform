import { beforeEach, expect, it } from "vitest";
import { rememberAuthReturnPath, consumeAuthReturnPath } from "@/lib/auth/auth-return-path";
const id = "01900000-0000-7000-8000-000000000001";
beforeEach(() => window.sessionStorage.clear());
it("restores only safe internal reminder destinations, including the selected item", () => {
  for (const target of [`/my-programs/${id}/activities#activity-${id}`, `/my-programs/${id}/activities#session-closure-${id}`, "/invitations"]) {
    rememberAuthReturnPath(target);expect(consumeAuthReturnPath()).toBe(target);expect(consumeAuthReturnPath()).toBeUndefined();
  }
});
it("rejects external redirects, encoded paths and arbitrary fragments", () => {
  for (const target of ["https://evil.test", "//evil.test", "/\\evil.test", `/my-programs/${id}/activities?next=https://evil.test`,
    `/my-programs/${id}/activities#anything`, "/%2f%2fevil.test", "/organizations/other"]) {
    rememberAuthReturnPath(target);expect(consumeAuthReturnPath()).toBeUndefined();
  }
});
