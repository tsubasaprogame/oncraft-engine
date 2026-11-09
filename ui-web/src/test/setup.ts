import '@testing-library/jest-dom/vitest'

class DeterministicResizeObserver implements ResizeObserver {
  private readonly callback: ResizeObserverCallback

  constructor(callback: ResizeObserverCallback) {
    this.callback = callback
  }

  observe(target: Element): void {
    const contentRect = {
      x: 0,
      y: 0,
      top: 0,
      right: 1200,
      bottom: 800,
      left: 0,
      width: 1200,
      height: 800,
      toJSON: () => ({}),
    } as DOMRectReadOnly
    this.callback([{ target, contentRect } as ResizeObserverEntry], this)
  }

  unobserve(): void {}
  disconnect(): void {}
}

globalThis.ResizeObserver = DeterministicResizeObserver
