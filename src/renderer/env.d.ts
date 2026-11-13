export {};
declare global {
  interface Window {
    adis: {
      runtime: { sandboxed: boolean; contextIsolated: boolean };
      invoke: (method: string, args?: any) => Promise<any>;
      onEvent: (callback: (event: any) => void) => () => void;
    };
  }
}
