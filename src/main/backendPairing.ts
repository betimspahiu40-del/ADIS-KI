import { networkInterfaces } from "node:os";
import { z } from "zod";

export function mobileEndpoints(url: string, adapters = networkInterfaces()) {
  const local = new URL(url);
  if (local.protocol !== "https:" || !["localhost", "127.0.0.1", "[::1]"].includes(local.hostname))
    throw new Error("Android am Laptop mit dem lokalen HTTPS-Backend verbinden.");
  const urls = new Set<string>();
  for (const [name, addresses] of Object.entries(adapters)) {
    if (/vEthernet|VirtualBox|Docker|Loopback|VMware/i.test(name)) continue;
    for (const { family, internal, address } of addresses ?? []) {
      if (internal || family !== "IPv4") continue;
      const [a, b] = address.split(".").map(Number);
      if (a !== 10 && !(a === 172 && b >= 16 && b <= 31) && !(a === 192 && b === 168) &&
          !(a === 100 && b >= 64 && b < 128)) continue;
      const remote = new URL(local.origin);
      remote.hostname = address;
      urls.add(remote.origin);
      if (urls.size === 6) return Array.from(urls);
    }
  }
  if (!urls.size) throw new Error("Laptop und Handy mit demselben privaten Netzwerk verbinden.");
  return Array.from(urls);
}

export function pairingPayload(urls: string[], grant: unknown) {
  // Allow-list the three fields the phone actually needs. No master credentials in the QR.
  const ticket = z.object({
    fingerprint: z.string().regex(/^[0-9a-f]{64}$/i),
    code: z.string().regex(/^[A-Za-z0-9_-]{43}$/),
    expires: z.string().datetime(),
  }).parse(grant);
  const validity = Date.parse(ticket.expires) - Date.now();
  if (validity <= 0 || validity > 360000) throw new Error("Kopplung ist abgelaufen.");
  return { type: "adis-backend-v1", urls, ...ticket };
}
