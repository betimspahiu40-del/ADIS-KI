/** Keep a deliberate selection if it still exists after the server comes back. */
export function selectChatModel(available: string[], current: string, preferred?: string): string {
  return [current, preferred, "adis20-8b:ad1"].find(name => name && available.includes(name))
    || available.find(name => /^adis/i.test(name)) || available[0] || "";
}

export function reconnectDelay(failures: number) {
  return failures <= 0 ? 20000 : Math.min(15000, 2000 * 2 ** (failures - 1));
}
