import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { silentHttpContext } from '../interceptors/http-context-tokens';

export interface Branding {
  productName: string;
  brandColor: string | null;
  sidebarColor: string | null;
  logoUrl: string | null;
  logoDarkUrl: string | null;
  faviconUrl: string | null;
  supportUrl: string | null;
  showPoweredBy: boolean;
}

export const BRANDING_DOCUMENT_TYPE = 'Branding';
const FRAMEWORK = 'Baobab';
const DEFAULTS: Branding = {
  productName: FRAMEWORK, brandColor: null, sidebarColor: null, logoUrl: null, logoDarkUrl: null,
  faviconUrl: null, supportUrl: null, showPoweredBy: true
};

/**
 * The site's or workspace's branding from /api/branding, applied to the page: title, favicon and the design tokens
 * Desk and vant-flow forms share. Values were validated by the server; colours are still checked before use.
 */
@Injectable({ providedIn: 'root' })
export class BrandingService {
  private readonly http = inject(HttpClient);
  readonly current = signal<Branding>(DEFAULTS);

  readonly productName = computed(() => this.current().productName || FRAMEWORK);
  readonly deskName = computed(() => this.productName() === FRAMEWORK ? `${FRAMEWORK} Desk` : this.productName());
  readonly logo = computed(() => this.current().logoUrl || 'logo.png');
  readonly logoOnDark = computed(() => this.current().logoDarkUrl || this.current().logoUrl || 'logo.png');
  readonly poweredBy = computed(() => this.current().showPoweredBy && this.productName() !== FRAMEWORK);

  /** Loads the branding for this visitor; {@code fresh} skips the browser's one-minute cache, as after an edit. */
  async load(fresh = false): Promise<void> {
    try {
      const headers = fresh ? { 'Cache-Control': 'no-cache' } : undefined;
      const branding = await firstValueFrom(this.http.get<Branding>('/api/branding', { context: silentHttpContext(), headers }));
      this.apply({ ...DEFAULTS, ...branding });
    } catch {
      this.apply(this.current());
    }
  }

  apply(branding: Branding): void {
    this.current.set(branding);
    if (typeof document === 'undefined') return;
    document.title = this.deskName();
    this.setFavicon(branding.faviconUrl || 'favicon.ico');
    const root = document.documentElement.style;
    const brand = channels(branding.brandColor);
    if (brand) {
      root.setProperty('--bb-brand', brand.join(' '));
      root.setProperty('--bb-brand-foreground', readableOn(brand).join(' '));
      root.setProperty('--bb-brand-muted', mix(brand, [255, 255, 255], 0.9).join(' '));
      // vant-flow uses the whole scale (hover, pressed, rings); success keeps its own green.
      for (const [shade, value] of Object.entries(brandScale(brand))) root.setProperty(`--vf-primary-${shade}`, value.join(' '));
      for (const [shade, value] of Object.entries(SUCCESS)) root.setProperty(`--vf-success-${shade}`, value);
    } else {
      ['--bb-brand', '--bb-brand-foreground', '--bb-brand-muted'].forEach(name => root.removeProperty(name));
      for (const shade of Object.keys(LIGHTER).concat(Object.keys(DARKER))) root.removeProperty(`--vf-primary-${shade}`);
      for (const shade of Object.keys(SUCCESS)) root.removeProperty(`--vf-success-${shade}`);
    }
    const sidebar = channels(branding.sidebarColor);
    if (sidebar) {
      const foreground = readableOn(sidebar);
      root.setProperty('--bb-sidebar', sidebar.join(' '));
      root.setProperty('--bb-sidebar-foreground', mix(foreground, sidebar, 0.12).join(' '));
      root.setProperty('--bb-sidebar-accent', mix(sidebar, foreground, 0.1).join(' '));
      root.setProperty('--bb-sidebar-accent-foreground', foreground.join(' '));
      root.setProperty('--bb-sidebar-border', mix(sidebar, foreground, 0.16).join(' '));
    } else {
      ['--bb-sidebar', '--bb-sidebar-foreground', '--bb-sidebar-accent', '--bb-sidebar-accent-foreground', '--bb-sidebar-border']
        .forEach(name => root.removeProperty(name));
    }
  }

  private setFavicon(href: string): void {
    let link = document.querySelector<HTMLLinkElement>('link[rel="icon"]');
    if (!link) {
      link = document.createElement('link');
      link.rel = 'icon';
      document.head.appendChild(link);
    }
    if (link.getAttribute('href') !== href) link.href = href;
  }
}

type Rgb = [number, number, number];

// How far each shade moves toward white or black from the brand colour, which is shade 600.
const LIGHTER: Record<string, number> = { 100: 0.82, 200: 0.64, 300: 0.45, 400: 0.25, 500: 0.1 };
const DARKER: Record<string, number> = { 700: 0.15, 800: 0.3, 900: 0.45, 950: 0.65 };
const SUCCESS: Record<string, string> = {
  50: '232 246 239', 100: '208 237 222', 200: '164 219 192', 300: '110 196 155', 400: '60 170 118',
  500: '30 152 100', 600: '22 137 90', 700: '17 110 72', 800: '14 88 58', 900: '12 70 47', 950: '6 40 27'
};

export function brandScale(brand: Rgb): Record<string, Rgb> {
  const scale: Record<string, Rgb> = {};
  for (const [shade, amount] of Object.entries(LIGHTER)) scale[shade] = mix(brand, [255, 255, 255], amount);
  for (const [shade, amount] of Object.entries(DARKER)) scale[shade] = mix(brand, [0, 0, 0], amount);
  return scale;
}

export function channels(hex: string | null | undefined): Rgb | null {
  const match = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(hex?.trim() ?? '');
  return match ? [parseInt(match[1], 16), parseInt(match[2], 16), parseInt(match[3], 16)] : null;
}

/** White or near-black, whichever reads better on {@code colour} (WCAG relative luminance). */
export function readableOn(colour: Rgb): Rgb {
  const [r, g, b] = colour.map(value => {
    const c = value / 255;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  });
  const luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
  return (1.05) / (luminance + 0.05) >= (luminance + 0.05) / 0.05 ? [255, 255, 255] : [24, 27, 36];
}

function mix(from: Rgb, to: Rgb, amount: number): Rgb {
  return from.map((value, index) => Math.round(value + (to[index] - value) * amount)) as Rgb;
}
