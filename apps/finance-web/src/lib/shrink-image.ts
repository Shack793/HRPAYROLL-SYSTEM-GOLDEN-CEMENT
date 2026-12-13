/**
 * Makes a big phone photo small enough to send several at once over mobile data: a JPEG, PNG or WebP over 1.5 MB is
 * redrawn at most 2400 px on its long side as a JPEG. Text on a slip stays readable at that size. Anything else (PDFs,
 * HEIC, small photos), or a photo the browser can't redraw, is sent as it is.
 */
const SHRINKABLE = ["image/jpeg", "image/png", "image/webp"];

export async function shrinkImage(file: File, { maxEdge = 2400, quality = 0.85, over = 1.5 * 1024 * 1024 } = {}): Promise<File> {
  if (!SHRINKABLE.includes(file.type) || file.size <= over || typeof createImageBitmap !== "function" || typeof document === "undefined") return file;
  try {
    const bitmap = await createImageBitmap(file);
    const scale = Math.min(1, maxEdge / Math.max(bitmap.width, bitmap.height));
    const width = Math.max(1, Math.round(bitmap.width * scale));
    const height = Math.max(1, Math.round(bitmap.height * scale));
    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext("2d");
    if (!ctx) { bitmap.close(); return file; }
    ctx.fillStyle = "#ffffff"; // a transparent PNG gets a white page, not a black one
    ctx.fillRect(0, 0, width, height);
    ctx.drawImage(bitmap, 0, 0, width, height);
    bitmap.close();
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, "image/jpeg", quality));
    if (!blob || blob.size >= file.size) return file;
    return new File([blob], `${file.name.replace(/\.[^.]+$/, "")}.jpg`, { type: "image/jpeg", lastModified: file.lastModified });
  } catch {
    return file;
  }
}
