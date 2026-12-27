// Reads a zip file: a map from name to bytes.
export async function unzip(blob) {
  const bytes = new Uint8Array(await blob.arrayBuffer()), view = new DataView(bytes.buffer), text = new TextDecoder();
  let end = bytes.length - 22;
  while (end >= 0 && view.getUint32(end, true) !== 0x06054b50) end--;
  if (end < 0) throw new Error('The saved copy is damaged.');
  const count = view.getUint16(end + 10, true), files = new Map();
  let at = view.getUint32(end + 16, true);
  const all = [];
  for (let i = 0; i < count; i++) {
    if (view.getUint32(at, true) !== 0x02014b50) throw new Error('The saved copy is damaged.');
    const method = view.getUint16(at + 10, true), size = view.getUint32(at + 20, true), n = view.getUint16(at + 28, true);
    const name = text.decode(bytes.subarray(at + 46, at + 46 + n)), local = view.getUint32(at + 42, true);
    at += 46 + n + view.getUint16(at + 30, true) + view.getUint16(at + 32, true);
    const from = local + 30 + view.getUint16(local + 26, true) + view.getUint16(local + 28, true), body = bytes.subarray(from, from + size);
    if (method !== 0 && method !== 8) throw new Error('The saved copy is packed in an unknown way.');
    all.push((method ? new Response(new Blob([body]).stream().pipeThrough(new DecompressionStream('deflate-raw'))).arrayBuffer() : Promise.resolve(body.slice().buffer))
      .then(b => files.set(name, b)));
  }
  await Promise.all(all);
  return files;
}
