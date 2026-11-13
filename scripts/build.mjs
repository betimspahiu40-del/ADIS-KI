import { build } from "vite";
import { build as bundle } from "esbuild";
await build();
await bundle({
  entryPoints: ["src/main/index.ts"],
  bundle: true,
  platform: "node",
  target: "node24",
  format: "cjs",
  outfile: "dist/main/index.cjs",
  external: ["electron"],
  sourcemap: true,
});
await bundle({
  entryPoints: ["src/preload/index.ts"],
  bundle: true,
  platform: "node",
  target: "node24",
  format: "cjs",
  outfile: "dist/preload/index.cjs",
  external: ["electron"],
});
