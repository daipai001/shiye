import { computed, ref } from 'vue';
import { updateSettings, type ExtensionSettings } from '../../src/lib/storage';

const BALL_SIZE = 54;
const VIEWPORT_MARGIN = 8;
const DEFAULT_BALL_MARGIN = 24;
const DEFAULT_PANEL_WIDTH = 480;
const DEFAULT_PANEL_HEIGHT = 640;
const MIN_PANEL_WIDTH = 360;
const MIN_PANEL_HEIGHT = 420;

export interface PanelLayoutOptions {
  onTogglePanel: () => void;
}

export function usePanelLayout(options: PanelLayoutOptions) {
  const panelOpen = ref(false);
  const panelEl = ref<HTMLElement | null>(null);
  const viewportWidth = ref(window.innerWidth);
  const viewportHeight = ref(window.innerHeight);
  const ballX = ref(window.innerWidth - DEFAULT_BALL_MARGIN - BALL_SIZE);
  const ballY = ref(window.innerHeight - DEFAULT_BALL_MARGIN - BALL_SIZE);
  const panelLeft = ref(0);
  const panelTop = ref(0);
  const panelWidth = ref(DEFAULT_PANEL_WIDTH);
  const panelHeight = ref(DEFAULT_PANEL_HEIGHT);
  const panelAnchorRight = ref(true);
  const panelAnchorBottom = ref(true);
  const resizing = ref(false);
  const panelDragging = ref(false);
  const ballPositionReady = ref(false);

  const ballStyle = computed(() => ({
    left: `${ballX.value}px`,
    top: `${ballY.value}px`,
  }));

  const renderPanelWidth = computed(() => {
    return Math.min(panelWidth.value, Math.max(260, viewportWidth.value - VIEWPORT_MARGIN * 2));
  });

  const renderPanelHeight = computed(() => {
    return Math.min(panelHeight.value, Math.max(300, viewportHeight.value - VIEWPORT_MARGIN * 2));
  });

  const panelStyle = computed(() => ({
    width: `${renderPanelWidth.value}px`,
    height: `${renderPanelHeight.value}px`,
    left: `${panelLeft.value}px`,
    top: `${panelTop.value}px`,
  }));

  function clamp(value: number, min: number, max: number): number {
    return Math.min(Math.max(value, min), Math.max(min, max));
  }

  function anchoredPanelPosition(): { left: number; top: number } {
    const width = renderPanelWidth.value;
    const height = renderPanelHeight.value;
    const margin = VIEWPORT_MARGIN;
    const maxLeft = Math.max(margin, viewportWidth.value - width - margin);
    const maxTop = Math.max(margin, viewportHeight.value - height - margin);
    const left = panelAnchorRight.value ? ballX.value + BALL_SIZE - width : ballX.value;
    const top = panelAnchorBottom.value ? ballY.value + BALL_SIZE - height : ballY.value;
    return {
      left: clamp(left, margin, maxLeft),
      top: clamp(top, margin, maxTop),
    };
  }

  function positionPanel() {
    const base = anchoredPanelPosition();
    panelLeft.value = base.left;
    panelTop.value = base.top;
  }

  function updateAnchorFromPanel() {
    const width = renderPanelWidth.value;
    const height = renderPanelHeight.value;
    const margin = VIEWPORT_MARGIN;
    ballX.value = clamp(
      panelAnchorRight.value ? panelLeft.value + width - BALL_SIZE : panelLeft.value,
      margin,
      Math.max(margin, viewportWidth.value - BALL_SIZE - margin),
    );
    ballY.value = clamp(
      panelAnchorBottom.value ? panelTop.value + height - BALL_SIZE : panelTop.value,
      margin,
      Math.max(margin, viewportHeight.value - BALL_SIZE - margin),
    );
    ballPositionReady.value = true;
  }

  function clampBallPosition() {
    ballX.value = clamp(
      ballX.value,
      VIEWPORT_MARGIN,
      Math.max(VIEWPORT_MARGIN, viewportWidth.value - BALL_SIZE - VIEWPORT_MARGIN),
    );
    ballY.value = clamp(
      ballY.value,
      VIEWPORT_MARGIN,
      Math.max(VIEWPORT_MARGIN, viewportHeight.value - BALL_SIZE - VIEWPORT_MARGIN),
    );
  }

  function defaultBallPosition() {
    ballX.value = Math.max(VIEWPORT_MARGIN, viewportWidth.value - DEFAULT_BALL_MARGIN - BALL_SIZE);
    ballY.value = Math.max(VIEWPORT_MARGIN, viewportHeight.value - DEFAULT_BALL_MARGIN - BALL_SIZE);
  }

  function updateBallAnchorSides() {
    panelAnchorRight.value = ballX.value + BALL_SIZE / 2 > viewportWidth.value / 2;
    panelAnchorBottom.value = ballY.value + BALL_SIZE / 2 > viewportHeight.value / 2;
  }

  function applyUiPrefs(next: ExtensionSettings) {
    if (next.ballPosition) {
      ballX.value = next.ballPosition.x;
      ballY.value = next.ballPosition.y;
      ballPositionReady.value = true;
      clampBallPosition();
    } else if (!ballPositionReady.value) {
      defaultBallPosition();
      ballPositionReady.value = true;
    }
    panelAnchorRight.value = next.panelAnchorRight !== false;
    panelAnchorBottom.value = next.panelAnchorBottom !== false;
    if (Number.isFinite(next.panelWidth)) {
      panelWidth.value = clamp(
        next.panelWidth,
        MIN_PANEL_WIDTH,
        viewportWidth.value - VIEWPORT_MARGIN * 2,
      );
    }
    if (Number.isFinite(next.panelHeight)) {
      panelHeight.value = clamp(
        next.panelHeight,
        MIN_PANEL_HEIGHT,
        viewportHeight.value - VIEWPORT_MARGIN * 2,
      );
    }
    if (panelOpen.value) positionPanel();
  }

  async function persistUiPrefs() {
    await updateSettings({
      ballPosition: {
        x: Math.round(ballX.value),
        y: Math.round(ballY.value),
      },
      panelAnchorRight: panelAnchorRight.value,
      panelAnchorBottom: panelAnchorBottom.value,
      panelWidth: Math.round(panelWidth.value),
      panelHeight: Math.round(panelHeight.value),
    });
  }

  function onWindowResize() {
    viewportWidth.value = window.innerWidth;
    viewportHeight.value = window.innerHeight;
    clampBallPosition();
    panelWidth.value = clamp(
      panelWidth.value,
      MIN_PANEL_WIDTH,
      Math.max(260, viewportWidth.value - VIEWPORT_MARGIN * 2),
    );
    panelHeight.value = clamp(
      panelHeight.value,
      MIN_PANEL_HEIGHT,
      Math.max(300, viewportHeight.value - VIEWPORT_MARGIN * 2),
    );
    if (panelOpen.value) {
      positionPanel();
    } else {
      updateBallAnchorSides();
    }
  }

  let ballDrag: {
    startX: number;
    startY: number;
    originX: number;
    originY: number;
    moved: boolean;
  } | null = null;
  let suppressBallClickUntil = 0;

  function onBallPointerDown(event: PointerEvent) {
    if (event.button !== 0) return;
    ballDrag = {
      startX: event.clientX,
      startY: event.clientY,
      originX: ballX.value,
      originY: ballY.value,
      moved: false,
    };
    (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
  }

  function onBallPointerMove(event: PointerEvent) {
    if (!ballDrag) return;
    const dx = event.clientX - ballDrag.startX;
    const dy = event.clientY - ballDrag.startY;
    if (!ballDrag.moved && Math.hypot(dx, dy) < 4) return;
    ballDrag.moved = true;
    ballX.value = clamp(
      ballDrag.originX + dx,
      VIEWPORT_MARGIN,
      Math.max(VIEWPORT_MARGIN, viewportWidth.value - BALL_SIZE - VIEWPORT_MARGIN),
    );
    ballY.value = clamp(
      ballDrag.originY + dy,
      VIEWPORT_MARGIN,
      Math.max(VIEWPORT_MARGIN, viewportHeight.value - BALL_SIZE - VIEWPORT_MARGIN),
    );
    if (panelOpen.value) positionPanel();
  }

  function onBallPointerUp(event: PointerEvent) {
    if (!ballDrag) return;
    const moved = ballDrag.moved;
    ballDrag = null;
    try {
      (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
    } catch {
      // 指针已释放
    }
    if (moved) {
      suppressBallClickUntil = Date.now() + 250;
      updateBallAnchorSides();
      void persistUiPrefs();
    }
  }

  function onBallClick() {
    if (Date.now() < suppressBallClickUntil) return;
    options.onTogglePanel();
  }

  let panelDrag: {
    startX: number;
    startY: number;
    left: number;
    top: number;
    moved: boolean;
  } | null = null;

  function startPanelDrag(event: PointerEvent) {
    if (event.button !== 0 || resizing.value) return;
    const target = event.target as HTMLElement | null;
    if (target?.closest('button, a, input, select, textarea')) return;
    event.preventDefault();
    panelDragging.value = true;
    panelDrag = {
      startX: event.clientX,
      startY: event.clientY,
      left: panelLeft.value,
      top: panelTop.value,
      moved: false,
    };
    (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
  }

  function onPanelDragMove(event: PointerEvent) {
    if (!panelDrag) return;
    const dx = event.clientX - panelDrag.startX;
    const dy = event.clientY - panelDrag.startY;
    if (!panelDrag.moved && Math.hypot(dx, dy) < 3) return;
    panelDrag.moved = true;
    const margin = VIEWPORT_MARGIN;
    const width = renderPanelWidth.value;
    const height = renderPanelHeight.value;
    const left = clamp(
      panelDrag.left + dx,
      margin,
      Math.max(margin, viewportWidth.value - width - margin),
    );
    const top = clamp(
      panelDrag.top + dy,
      margin,
      Math.max(margin, viewportHeight.value - height - margin),
    );
    panelLeft.value = left;
    panelTop.value = top;
  }

  function endPanelDrag(event: PointerEvent) {
    if (!panelDrag) return;
    const moved = panelDrag.moved;
    panelDrag = null;
    panelDragging.value = false;
    try {
      (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
    } catch {
      // 指针已释放
    }
    if (moved) {
      updateAnchorFromPanel();
      void persistUiPrefs();
    }
  }

  function closePanel() {
    if (!panelOpen.value) return;
    updateAnchorFromPanel();
    panelOpen.value = false;
    void persistUiPrefs();
  }

  function onDocumentPointerDown(event: PointerEvent) {
    if (!panelOpen.value) return;
    if (panelEl.value && event.composedPath().includes(panelEl.value)) return;
    closePanel();
  }

  type ResizeCorner = 'nw' | 'ne' | 'sw' | 'se';

  let resizeDrag: {
    startX: number;
    startY: number;
    width: number;
    height: number;
    left: number;
    top: number;
    corner: ResizeCorner;
  } | null = null;

  function startResize(event: PointerEvent, corner: ResizeCorner) {
    if (event.button !== 0) return;
    event.preventDefault();
    event.stopPropagation();
    resizing.value = true;
    resizeDrag = {
      startX: event.clientX,
      startY: event.clientY,
      width: renderPanelWidth.value,
      height: renderPanelHeight.value,
      left: panelLeft.value,
      top: panelTop.value,
      corner,
    };
    (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
  }

  function onResizeMove(event: PointerEvent) {
    if (!resizeDrag) return;
    const margin = VIEWPORT_MARGIN;
    const dx = event.clientX - resizeDrag.startX;
    const dy = event.clientY - resizeDrag.startY;
    const minWidth = Math.min(MIN_PANEL_WIDTH, viewportWidth.value - margin * 2);
    const minHeight = Math.min(MIN_PANEL_HEIGHT, viewportHeight.value - margin * 2);
    const startRight = resizeDrag.left + resizeDrag.width;
    const startBottom = resizeDrag.top + resizeDrag.height;
    let width = resizeDrag.width;
    let height = resizeDrag.height;
    let left = resizeDrag.left;
    let top = resizeDrag.top;

    const maxWidthEast = viewportWidth.value - margin - resizeDrag.left;
    const maxWidthWest = startRight - margin;
    const maxHeightSouth = viewportHeight.value - margin - resizeDrag.top;
    const maxHeightNorth = startBottom - margin;

    if (resizeDrag.corner.includes('e')) {
      width = clamp(resizeDrag.width + dx, minWidth, Math.max(minWidth, maxWidthEast));
    }
    if (resizeDrag.corner.includes('w')) {
      width = clamp(resizeDrag.width - dx, minWidth, Math.max(minWidth, maxWidthWest));
      left = startRight - width;
    }
    if (resizeDrag.corner.includes('s')) {
      height = clamp(resizeDrag.height + dy, minHeight, Math.max(minHeight, maxHeightSouth));
    }
    if (resizeDrag.corner.includes('n')) {
      height = clamp(resizeDrag.height - dy, minHeight, Math.max(minHeight, maxHeightNorth));
      top = startBottom - height;
    }

    panelLeft.value = left;
    panelTop.value = top;
    panelWidth.value = width;
    panelHeight.value = height;
  }

  function endResize(event: PointerEvent) {
    if (!resizeDrag) return;
    resizeDrag = null;
    resizing.value = false;
    try {
      (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
    } catch {
      // 指针已释放
    }
    updateAnchorFromPanel();
    void persistUiPrefs();
  }

  return {
    panelOpen,
    panelEl,
    panelStyle,
    ballStyle,
    resizing,
    panelDragging,
    applyUiPrefs,
    positionPanel,
    closePanel,
    onWindowResize,
    onBallPointerDown,
    onBallPointerMove,
    onBallPointerUp,
    onBallClick,
    startPanelDrag,
    onPanelDragMove,
    endPanelDrag,
    onDocumentPointerDown,
    startResize,
    onResizeMove,
    endResize,
  };
}
