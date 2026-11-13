import { it, expect } from "vitest";
import { Backend } from "../src/main/backend";
it("restricts unencrypted backend to loopback", () => {
  expect(
    () => new Backend({ url: "http://192.0.2.1", token: "x", pin: "" }),
  ).toThrow("HTTPS");
});
it("requires a certificate pin for TLS", () => {
  expect(
    () => new Backend({ url: "https://localhost:8443", token: "x", pin: "" }),
  ).toThrow();
});
it("rejects credentials in URLs", () => {
  expect(
    () =>
      new Backend({
        url: "https://user:pass@example.com",
        token: "x",
        pin: "a".repeat(64),
      }),
  ).toThrow();
});
it("permits pinned local TLS", () => {
  expect(
    () =>
      new Backend({
        url: "https://localhost:8443",
        token: "x",
        pin: "A".repeat(64),
      }),
  ).not.toThrow();
});
