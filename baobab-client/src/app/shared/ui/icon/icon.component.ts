import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

export type IconName =
  | 'bell'
  | 'blocks'
  | 'chevron-left'
  | 'chevron-right'
  | 'circle'
  | 'database'
  | 'file-text'
  | 'folder'
  | 'hammer'
  | 'home'
  | 'layers'
  | 'list'
  | 'panel-left'
  | 'plus'
  | 'search'
  | 'settings'
  | 'sparkles'
  | 'x'
  | 'tree-deciduous'
  | 'code';

const ICON_PATHS: Record<IconName, string[]> = {
  bell: ['M15 17h5l-1.4-1.4A2 2 0 0 1 18 14.2V11a6 6 0 1 0-12 0v3.2a2 2 0 0 1-.6 1.4L4 17h5', 'M10 17a2 2 0 0 0 4 0'],
  blocks: ['M4 4h7v7H4z', 'M13 4h7v7h-7z', 'M4 13h7v7H4z', 'M13 13h7v7h-7z'],
  'chevron-left': ['m15 18-6-6 6-6'],
  'chevron-right': ['m9 18 6-6-6-6'],
  circle: ['M12 12m-8 0a8 8 0 1 0 16 0a8 8 0 1 0 -16 0'],
  database: ['M12 3c-4.4 0-8 1.8-8 4v10c0 2.2 3.6 4 8 4s8-1.8 8-4V7c0-2.2-3.6-4-8-4Z', 'M4 7c0 2.2 3.6 4 8 4s8-1.8 8-4', 'M4 12c0 2.2 3.6 4 8 4s8-1.8 8-4'],
  'file-text': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'M9 13h6', 'M9 17h6', 'M9 9h1'],
  folder: ['M3 7.5A2.5 2.5 0 0 1 5.5 5H10l2 2h6.5A2.5 2.5 0 0 1 21 9.5v8A2.5 2.5 0 0 1 18.5 20h-13A2.5 2.5 0 0 1 3 17.5z'],
  hammer: ['m14 12 6.1-6.1a1.5 1.5 0 0 0-2.1-2.1L12 9.9', 'M11 11 4 18', 'm3 21 3-1 11-11-2-2L4 18z'],
  home: ['m3 11 9-8 9 8', 'M5 10v10h14V10', 'M9 20v-6h6v6'],
  layers: ['m12 3 9 4.5-9 4.5L3 7.5 12 3Z', 'm3 12 9 4.5 9-4.5', 'm3 16.5 9 4.5 9-4.5'],
  list: ['M8 6h13', 'M8 12h13', 'M8 18h13', 'M3 6h.01', 'M3 12h.01', 'M3 18h.01'],
  'panel-left': ['M3 5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z', 'M9 3v18'],
  plus: ['M12 5v14', 'M5 12h14'],
  search: ['m21 21-4.3-4.3', 'M10.5 18a7.5 7.5 0 1 1 0-15 7.5 7.5 0 0 1 0 15Z'],
  settings: ['M12 3v2', 'M12 19v2', 'M4.9 4.9l1.4 1.4', 'M17.7 17.7l1.4 1.4', 'M3 12h2', 'M19 12h2', 'M4.9 19.1l1.4-1.4', 'M17.7 6.3l1.4-1.4', 'M12 16a4 4 0 1 0 0-8a4 4 0 0 0 0 8'],
  sparkles: ['M12 3l1.6 4.4L18 9l-4.4 1.6L12 15l-1.6-4.4L6 9l4.4-1.6L12 3Z', 'm19 14 .8 2.2L22 17l-2.2.8L19 20l-.8-2.2L16 17l2.2-.8L19 14Z', 'M5 14l.8 2.2L8 17l-2.2.8L5 20l-.8-2.2L2 17l2.2-.8L5 14Z'],
  x: ['m18 6-12 12', 'm6 6 12 12'],
  'tree-deciduous': ['M13.02 5.23a4 4 0 1 0-4.14-1.42 4 4 0 0 0-4.22 5.06 4 4 0 0 0 1.25 7.13H20A4 4 0 0 0 16 11V11a4 4 0 0 0-2.98-5.77z', 'M12 16v6'],
  code: ['m16 18 6-6-6-6', 'M8 6l-6 6 6 6']
};

@Component({
  selector: 'app-icon',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <svg
      [attr.width]="size()"
      [attr.height]="size()"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.8"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true">
      @for (path of paths(); track path) {
        <path [attr.d]="path"></path>
      }
    </svg>
  `
})
export class IconComponent {
  readonly name = input.required<IconName>();
  readonly size = input(18);

  protected readonly paths = computed(() => ICON_PATHS[this.name()]);
}
