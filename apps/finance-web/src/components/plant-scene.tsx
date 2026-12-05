import { financePath } from "@/lib/paths";

/** Changed whenever a file in public/operations changes: every address in the scene carries it, so browsers can keep them a week. */
const SCENE = financePath("/operations/index.html?v=20261204");

/**
 * The animated plant scene beside the public pages (welcome, unavailable, registration), on wide screens only, where the
 * side panel shows. The frame is in the page from the first byte, so the scene loads alongside the page instead of after
 * it; below 1000px the panel is hidden and a lazy frame that is never shown is never loaded, so phones skip its images.
 * The scene fades itself in once its pictures are in. It runs sandboxed, without access to this page.
 */
export function PlantScene() {
  return (
    <aside className="auth-brand auth-scene" aria-label="Golden Cement plant">
      <iframe className="auth-scene-frame" src={SCENE} title="Golden Cement factory operations illustration" sandbox="allow-scripts" loading="lazy" />
    </aside>
  );
}
