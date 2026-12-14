/** Split at word boundaries without silently dropping the rest of a voice reply. */
export function speechChunks(text: string, maximum = 1800): string[] {
  let remaining = text.replace(/[`#*_]/g, "").trim();
  const result: string[] = [];
  while (remaining.length > maximum) {
    const space = remaining.lastIndexOf(" ", maximum);
    let end = space > maximum / 2 ? space : maximum;
    if (/[\uD800-\uDBFF]/.test(remaining[end - 1])) end--;
    result.push(remaining.slice(0, end)); remaining = remaining.slice(end).trimStart();
  }
  if (remaining) result.push(remaining);
  return result;
}
