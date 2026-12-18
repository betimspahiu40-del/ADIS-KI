import { samePinnedLocalServer } from "../src/main/backend";
import { expect, it } from "vitest";
import type { NetworkInterfaceInfo } from "node:os";
import { mobileEndpoints, pairingPayload } from "../src/main/backendPairing";
import { reconnectDelay, selectChatModel } from "../src/shared/backendState";

function ip(address:string, internal=false) {
  return { family:"IPv4", internal, address } as NetworkInterfaceInfo;
}
it("offers only routable local or VPN IPv4 addresses for a local HTTPS pairing", () => {
  const net = {
    Loopback:[ip("127.0.0.1",true)], WiFi:[ip("192.168.1.10"),ip("192.168.1.10")],
    "vEthernet (WSL)":[ip("172.29.2.3")], VPN:[ip("100.115.34.255")], public:[ip("192.0.2.1")],
  };
  expect(mobileEndpoints("https://localhost:8443",net)).toEqual(["https://192.168.1.10:8443","https://100.115.34.255:8443"]);
  expect(() => mobileEndpoints("https://example.com",net)).toThrow();
  expect(() => mobileEndpoints("http://localhost:8000",net)).toThrow();
  expect(() => mobileEndpoints("https://localhost:8443",{})).toThrow();
});
it("only exports the short pairing grant and pin, never credentials", () => {
  const ticket = { code:"g".repeat(43),fingerprint:"a".repeat(64),expires:new Date(Date.now()+300000).toISOString() };
  const urls = ["https://192.168.0.2:8443"];
  const payload = pairingPayload(urls,{...ticket, token:"secret", id:1});
  expect(payload).toEqual({ type:"adis-backend-v1", urls, ...ticket });
  expect(() => pairingPayload(urls,{...ticket,expires:new Date(1).toISOString()})).toThrow();
  expect(() => pairingPayload(urls,{...ticket,fingerprint:""})).toThrow();
});
it("honors the configured model, defaults to ADIS and preserves an explicit selection", () => {
  const models=["qwen3.5:4b","adis20-8b:ad1","other"];
  expect(selectChatModel(models,"")).toBe("adis20-8b:ad1");
  expect(selectChatModel(models,"","other")).toBe("other");
  expect(selectChatModel(models,"qwen3.5:4b","other")).toBe("qwen3.5:4b");
});
it("reconnects quickly and backs off in an outage",()=>{
  expect([0,1,2,3,4,50].map(reconnectDelay)).toEqual([20000,2000,4000,8000,15000,15000]);
});

it("only refreshes credentials of the same pinned local backend", () => {
  const source = {url:"https://localhost:8443",pin:"b".repeat(64),token:"original"};
  const rotated = {...source,url:"https://127.0.0.1:9443",pin:source.pin.toUpperCase(),token:"updated"};
  expect(samePinnedLocalServer(source, rotated)).toBe(true);
  for (const change of [{url:"https://example.com"}, {url:"http://localhost:8443"},
      {url:"https://localhost@example.com"}, {pin:""}, {pin:"a".repeat(64)}]) {
    expect(samePinnedLocalServer(source,{...rotated,...change})).toBe(false);
  }
  expect(samePinnedLocalServer({...source,url:"https://example.com"},rotated)).toBe(false);
});
