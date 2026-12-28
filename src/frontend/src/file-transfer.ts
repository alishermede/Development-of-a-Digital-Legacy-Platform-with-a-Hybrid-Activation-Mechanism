/** Only inert raster image formats are previewed, based on bytes rather than an untrusted filename. */
export function imageMime(data: Uint8Array): string | undefined {
  const starts = (bytes: number[]) =>
    bytes.every((byte, i) => data[i] === byte);
  if (starts([137, 80, 78, 71, 13, 10, 26, 10])) return "image/png";
  if (starts([255, 216, 255])) return "image/jpeg";
  if (starts([71, 73, 70, 56, 55, 97]) || starts([71, 73, 70, 56, 57, 97]))
    return "image/gif";
  if (
    starts([82, 73, 70, 70]) &&
    data.length >= 12 &&
    [87, 69, 66, 80].every((byte, i) => data[i + 8] === byte)
  )
    return "image/webp";
  return undefined;
}
export function downloadName(name: string): string {
  return name.replace(/[\\/\x00-\x1f\x7f]/g, "_").trim() || "file";
}
