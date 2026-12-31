import { DestroyRef, Directive, ElementRef, Renderer2, inject, input, OnInit } from '@angular/core';

const MAX_SHARE = 0.7;
const WIDE = '(min-width: 1024px)';

/**
 * Lets a side panel be widened by dragging its left edge, up to 70% of the window, and remembers the width per
 * panel in this browser. Only on wide screens; on small ones the panel keeps its overlay width. Double-click the
 * handle, or press Home, to go back to the panel's own width.
 */
@Directive({ selector: '[bbResizablePanel]' })
export class ResizablePanelDirective implements OnInit {
  /** A short name for the panel; the width is kept under it. */
  readonly bbResizablePanel = input.required<string>();

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly renderer = inject(Renderer2);
  private readonly destroyed = inject(DestroyRef);
  private natural = 0;

  ngOnInit(): void {
    const handle = this.renderer.createElement('div') as HTMLDivElement;
    handle.setAttribute('role', 'separator');
    handle.setAttribute('aria-orientation', 'vertical');
    handle.setAttribute('aria-label', 'Resize panel');
    handle.title = 'Drag to widen. Double-click to reset.';
    handle.tabIndex = 0;
    handle.className = 'absolute inset-y-0 left-0 z-10 hidden w-1.5 -translate-x-1/2 cursor-col-resize transition-colors hover:bg-brand/40 focus-visible:bg-brand/60 focus-visible:outline-none lg:block';
    this.renderer.appendChild(this.host, handle);

    const saved = Number(localStorage.getItem(this.key()));
    if (saved > 0 && matchMedia(WIDE).matches) this.apply(saved);

    const down = (event: PointerEvent) => {
      if (!matchMedia(WIDE).matches) return;
      event.preventDefault();
      handle.setPointerCapture(event.pointerId);
      const startX = event.clientX;
      const startWidth = this.host.getBoundingClientRect().width;
      this.natural ||= this.naturalWidth();
      const move = (e: PointerEvent) => this.apply(startWidth + (startX - e.clientX));
      const up = () => {
        handle.removeEventListener('pointermove', move);
        handle.removeEventListener('pointerup', up);
        this.save();
      };
      handle.addEventListener('pointermove', move);
      handle.addEventListener('pointerup', up);
    };
    const keys = (event: KeyboardEvent) => {
      const width = this.host.getBoundingClientRect().width;
      if (event.key === 'ArrowLeft') this.apply(width + 32);
      else if (event.key === 'ArrowRight') this.apply(width - 32);
      else if (event.key === 'Home') return this.reset();
      else return;
      event.preventDefault();
      this.save();
    };
    const reset = () => this.reset();
    handle.addEventListener('pointerdown', down);
    handle.addEventListener('keydown', keys);
    handle.addEventListener('dblclick', reset);
    this.destroyed.onDestroy(() => {
      handle.removeEventListener('pointerdown', down);
      handle.removeEventListener('keydown', keys);
      handle.removeEventListener('dblclick', reset);
    });
  }

  private key(): string {
    return `baobab.panel-width.${this.bbResizablePanel()}`;
  }

  private naturalWidth(): number {
    const current = this.host.style.width;
    this.host.style.width = '';
    const width = this.host.getBoundingClientRect().width;
    this.host.style.width = current;
    return width;
  }

  private apply(width: number): void {
    const min = this.natural || this.naturalWidth();
    const max = Math.max(min, window.innerWidth * MAX_SHARE);
    const clamped = Math.round(Math.min(max, Math.max(min, width)));
    this.renderer.setStyle(this.host, 'width', `${clamped}px`);
    this.renderer.setStyle(this.host, 'max-width', 'none');
  }

  private save(): void {
    localStorage.setItem(this.key(), String(Math.round(this.host.getBoundingClientRect().width)));
  }

  private reset(): void {
    this.renderer.removeStyle(this.host, 'width');
    this.renderer.removeStyle(this.host, 'max-width');
    localStorage.removeItem(this.key());
  }
}
