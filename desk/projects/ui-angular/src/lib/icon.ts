import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

export type IconName =
  | 'activity'
  | 'palette'
  | 'mail'
  | 'life-buoy'
  | 'app-window'
  | 'arrow-right'
  | 'arrow-up-down'
  | 'bell'
  | 'calendar-clock'
  | 'book-open'
  | 'blocks'
  | 'bot'
  | 'grip-vertical'
  | 'pause'
  | 'play'
  | 'square'
  | 'external-link'
  | 'chevron-left'
  | 'chevron-right'
  | 'chevron-down'
  | 'chevron-up'
  | 'circle'
  | 'info'
  | 'triangle-alert'
  | 'columns'
  | 'filter'
  | 'database'
  | 'download'
  | 'upload'
  | 'eye'
  | 'file-code-2'
  | 'archive'
  | 'file-archive'
  | 'file-image'
  | 'file-video'
  | 'file-text'
  | 'folder'
  | 'list-tree'
  | 'folder-open'
  | 'folder-plus'
  | 'grid-3x3'
  | 'hammer'
  | 'hard-drive'
  | 'home'
  | 'key-round'
  | 'layers'
  | 'copy'
  | 'layout-grid'
  | 'list'
  | 'lock'
  | 'more-horizontal'
  | 'package'
  | 'panel-left'
  | 'panel-right'
  | 'paperclip'
  | 'plus'
  | 'refresh-cw'
  | 'save'
  | 'search'
  | 'settings'
  | 'shield-check'
  | 'sparkles'
  | 'timer'
  | 'trash'
  | 'truck'
  | 'share'
  | 'printer'
  | 'user'
  | 'users'
  | 'wrench'
  | 'x'
  | 'zap'
  | 'tree-deciduous'
  | 'unlock'
  | 'code'
  | 'check'
  | 'check-check'
  | 'pencil'
  | 'file-plus'
  | 'pencil-ruler'
  | 'log-in'
  | 'log-out'
  | 'loader';

const ICON_PATHS: Record<IconName, string[]> = {
  activity: ['M22 12h-4l-3 9L9 3l-3 9H2'],
  mail: ['M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z', 'm22 7-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 7'],
  palette: ['M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z', 'M13.5 6.5h.01', 'M17.5 10.5h.01', 'M8.5 7.5h.01', 'M6.5 12.5h.01'],
  'life-buoy': ['M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20z', 'M12 8a4 4 0 1 0 0 8 4 4 0 1 0 0-8z', 'M4.93 4.93l4.24 4.24', 'M14.83 9.17l4.24-4.24', 'M14.83 14.83l4.24 4.24', 'M9.17 14.83l-4.24 4.24'],
  'calendar-clock': ['M21 7.5V6a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h3.5', 'M16 2v4', 'M8 2v4', 'M3 10h5', 'M17.5 17.5 16 16.3V14', 'M22 16a6 6 0 1 1-12 0 6 6 0 0 1 12 0Z'],
  'app-window': ['M4 5a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v14H4z', 'M4 8h16', 'M8 5h.01', 'M11 5h.01'],
  'arrow-right': ['M5 12h14', 'm12 5 7 7-7 7'],
  'arrow-up-down': ['m21 16-4 4-4-4', 'M17 20V4', 'm3 8 4-4 4 4', 'M7 4v16'],
  bell: ['M15 17h5l-1.4-1.4A2 2 0 0 1 18 14.2V11a6 6 0 1 0-12 0v3.2a2 2 0 0 1-.6 1.4L4 17h5', 'M10 17a2 2 0 0 0 4 0'],
  'book-open': ['M2 4h7a4 4 0 0 1 4 4v12a3 3 0 0 0-3-3H2z', 'M22 4h-7a4 4 0 0 0-4 4v12a3 3 0 0 1 3-3h8z'],
  blocks: ['M4 4h7v7H4z', 'M13 4h7v7h-7z', 'M4 13h7v7H4z', 'M13 13h7v7h-7z'],
  bot: ['M12 8V4H8', 'M6 8h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z', 'M2 14h2', 'M20 14h2', 'M15 13v2', 'M9 13v2'],
  'grip-vertical': ['M9 5h.01', 'M9 12h.01', 'M9 19h.01', 'M15 5h.01', 'M15 12h.01', 'M15 19h.01'],
  pause: ['M6 4h4v16H6z', 'M14 4h4v16h-4z'],
  play: ['M6 3l14 9-14 9z'],
  square: ['M5 5h14v14H5z'],
  'external-link': ['M15 3h6v6', 'M10 14 21 3', 'M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6'],
  'chevron-left': ['m15 18-6-6 6-6'],
  'chevron-right': ['m9 18 6-6-6-6'],
  'chevron-down': ['m6 9 6 6 6-6'],
  'chevron-up': ['m18 15-6-6-6 6'],
  circle: ['M12 12m-8 0a8 8 0 1 0 16 0a8 8 0 1 0 -16 0'],
  info: ['M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0', 'M12 16v-4', 'M12 8h.01'],
  'triangle-alert': ['m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3', 'M12 9v4', 'M12 17h.01'],
  filter: ['M22 3H2l8 9.46V19l4 2v-8.54z'],
  columns: ['M12 3v18', 'M3 5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z'],
  database: ['M12 3c-4.4 0-8 1.8-8 4v10c0 2.2 3.6 4 8 4s8-1.8 8-4V7c0-2.2-3.6-4-8-4Z', 'M4 7c0 2.2 3.6 4 8 4s8-1.8 8-4', 'M4 12c0 2.2 3.6 4 8 4s8-1.8 8-4'],
  upload: ['M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4', 'm7 8 5-5 5 5', 'M12 3v12'],
  download: ['M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4', 'M7 10l5 5 5-5', 'M12 15V3'],
  eye: ['M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z', 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z'],
  'file-code-2': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'm10 13-2 2 2 2', 'm14 17 2-2-2-2'],
  archive: ['M3 3h18a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z', 'M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8', 'M10 12h4'],
  'file-archive': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'M10 12h4', 'M10 16h4'],
  'file-image': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'm8 17 2.5-3 2 2.4 1.5-1.8 2 2.4', 'M9 10h.01'],
  'file-video': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'm10 12 5 3-5 3z'],
  'file-text': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'M9 13h6', 'M9 17h6', 'M9 9h1'],
  folder: ['M3 7.5A2.5 2.5 0 0 1 5.5 5H10l2 2h6.5A2.5 2.5 0 0 1 21 9.5v8A2.5 2.5 0 0 1 18.5 20h-13A2.5 2.5 0 0 1 3 17.5z'],
  'folder-open': ['M6 14l1.5-3h11A2.5 2.5 0 0 1 21 14l-1.2 4.5A2 2 0 0 1 17.9 20H5.5A2.5 2.5 0 0 1 3 17.5v-10A2.5 2.5 0 0 1 5.5 5H10l2 2h5.5A2.5 2.5 0 0 1 20 9.5V11'],
  'folder-plus': ['M3 7.5A2.5 2.5 0 0 1 5.5 5H10l2 2h6.5A2.5 2.5 0 0 1 21 9.5v8A2.5 2.5 0 0 1 18.5 20h-13A2.5 2.5 0 0 1 3 17.5z', 'M12 11v6', 'M9 14h6'],
  'grid-3x3': ['M3 3h7v7H3z', 'M14 3h7v7h-7z', 'M3 14h7v7H3z', 'M14 14h7v7h-7z'],
  hammer: ['m14 12 6.1-6.1a1.5 1.5 0 0 0-2.1-2.1L12 9.9', 'M11 11 4 18', 'm3 21 3-1 11-11-2-2L4 18z'],
  'hard-drive': ['M3 6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z', 'M3 14h18', 'M7 17h.01', 'M11 17h.01'],
  home: ['m3 11 9-8 9 8', 'M5 10v10h14V10', 'M9 20v-6h6v6'],
  'key-round': ['M2 18a6 6 0 1 0 6-6 6 6 0 0 0-6 6Z', 'M14 14l8-8', 'M18 6l2 2', 'M16 8l2 2'],
  copy: ['M9 9h11v11H9z', 'M5 15H3V3h12v2'],
  layers: ['m12 3 9 4.5-9 4.5L3 7.5 12 3Z', 'm3 12 9 4.5 9-4.5', 'm3 16.5 9 4.5 9-4.5'],
  'layout-grid': ['M3 3h7v7H3z', 'M14 3h7v7h-7z', 'M3 14h7v7H3z', 'M14 14h7v7h-7z'],
  'list-tree': ['M21 12h-8', 'M21 6H8', 'M21 18h-8', 'M3 6v4c0 1.1.9 2 2 2h3', 'M3 10v6c0 1.1.9 2 2 2h3'],
  list: ['M8 6h13', 'M8 12h13', 'M8 18h13', 'M3 6h.01', 'M3 12h.01', 'M3 18h.01'],
  lock: ['M6 10h12v10H6z', 'M8 10V7a4 4 0 0 1 8 0v3'],
  'more-horizontal': ['M12 12h.01', 'M19 12h.01', 'M5 12h.01'],
  package: ['m16.5 9.4-9-5.2', 'M21 16V8l-9-5-9 5v8l9 5z', 'M3.3 7.4 12 12.5l8.7-5.1', 'M12 22V12'],
  'panel-left': ['M3 5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z', 'M9 3v18'],
  'panel-right': ['M3 5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z', 'M15 3v18'],
  paperclip: ['m21.4 11.6-8.5 8.5a5 5 0 0 1-7.1-7.1l9.2-9.2a3.5 3.5 0 1 1 5 5l-9.2 9.2a2 2 0 0 1-2.8-2.8l8.5-8.5'],
  plus: ['M12 5v14', 'M5 12h14'],
  'refresh-cw': ['M21 12a9 9 0 0 0-9-9 9.8 9.8 0 0 0-6.7 2.7L3 8', 'M3 3v5h5', 'M3 12a9 9 0 0 0 9 9 9.8 9.8 0 0 0 6.7-2.7L21 16', 'M16 16h5v5'],
  save: ['M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2Z', 'M17 21v-8H7v8', 'M7 3v5h8'],
  search: ['m21 21-4.3-4.3', 'M10.5 18a7.5 7.5 0 1 1 0-15 7.5 7.5 0 0 1 0 15Z'],
  settings: ['M12 3v2', 'M12 19v2', 'M4.9 4.9l1.4 1.4', 'M17.7 17.7l1.4 1.4', 'M3 12h2', 'M19 12h2', 'M4.9 19.1l1.4-1.4', 'M17.7 6.3l1.4-1.4', 'M12 16a4 4 0 1 0 0-8a4 4 0 0 0 0 8'],
  'shield-check': ['M20 13c0 5-3.5 7.5-8 9-4.5-1.5-8-4-8-9V5l8-3 8 3z', 'm9 12 2 2 4-4'],
  sparkles: ['M12 3l1.6 4.4L18 9l-4.4 1.6L12 15l-1.6-4.4L6 9l4.4-1.6L12 3Z', 'm19 14 .8 2.2L22 17l-2.2.8L19 20l-.8-2.2L16 17l2.2-.8L19 14Z', 'M5 14l.8 2.2L8 17l-2.2.8L5 20l-.8-2.2L2 17l2.2-.8L5 14Z'],
  timer: ['M10 2h4', 'M12 14l3-3', 'M12 22a8 8 0 1 0 0-16 8 8 0 0 0 0 16Z'],
  trash: ['M3 6h18', 'M8 6V4h8v2', 'M19 6l-1 14H6L5 6', 'M10 11v6', 'M14 11v6'],
  truck: ['M10 17H6a3 3 0 1 1 0-6h4V7h7l4 4v6h-2', 'M10 17a3 3 0 1 0 6 0', 'M18 17a3 3 0 1 0 0 0', 'M17 7v4h4'],
  share: ['M4 12v7a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7', 'M16 6l-4-4-4 4', 'M12 2v13'],
  printer: ['M6 9V2h12v7', 'M6 18H4a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-2', 'M6 14h12v8H6z'],
  user: ['M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2', 'M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8Z'],
  users: ['M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2', 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8Z', 'M22 21v-2a4 4 0 0 0-3-3.9', 'M16 3.1a4 4 0 0 1 0 7.8'],
  wrench: ['M14.7 6.3a4 4 0 0 0-5.4 5.4L3 18l3 3 6.3-6.3a4 4 0 0 0 5.4-5.4l-3 3-3-3z'],
  x: ['m18 6-12 12', 'm6 6 12 12'],
  zap: ['M13 2 3 14h8l-1 8 10-12h-8z'],
  'tree-deciduous': ['M13.02 5.23a4 4 0 1 0-4.14-1.42 4 4 0 0 0-4.22 5.06 4 4 0 0 0 1.25 7.13H20A4 4 0 0 0 16 11V11a4 4 0 0 0-2.98-5.77z', 'M12 16v6'],
  unlock: ['M6 10h12v10H6z', 'M8 10V7a4 4 0 0 1 7.6-1.8'],
  code: ['m16 18 6-6-6-6', 'M8 6l-6 6 6 6'],
  check: ['M20 6 9 17l-5-5'],
  'check-check': ['M18 6 7 17l-5-5', 'm22 10-7.5 7.5L13 16'],
  pencil: ['M21.2 6.8a2.8 2.8 0 0 0-4-4L3.8 16.2a2 2 0 0 0-.5.8l-1.3 4.4a.5.5 0 0 0 .6.6l4.4-1.3a2 2 0 0 0 .8-.5z', 'm15 5 4 4'],
  'file-plus': ['M14 3v5h5', 'M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z', 'M12 12v6', 'M9 15h6'],
  'pencil-ruler': ['M13 7 8.7 2.7a2.4 2.4 0 0 0-3.4 0L2.7 5.3a2.4 2.4 0 0 0 0 3.4L7 13', 'm8 6 2-2', 'm18 16 2-2', 'm17 11 4.3 4.3a2.4 2.4 0 0 1 0 3.4l-2.6 2.6a2.4 2.4 0 0 1-3.4 0L11 17', 'M21.2 6.8a2.8 2.8 0 0 0-4-4L3.8 16.2a2 2 0 0 0-.5.8l-1.3 4.4a.5.5 0 0 0 .6.6l4.4-1.3a2 2 0 0 0 .8-.5z'],
  'log-in': ['m10 17 5-5-5-5', 'M15 12H3', 'M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4'],
  'log-out': ['m16 17 5-5-5-5', 'M21 12H9', 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4'],
  loader: ['M21 12a9 9 0 1 1-6.2-8.6']
};

/** One of Baobab's line icons, in the colour of the text around it. */
@Component({
  selector: 'bb-icon',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: 'svg { display: block; }',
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
export class BbIcon {
  readonly name = input.required<IconName>();
  readonly size = input(18);

  protected readonly paths = computed(() => ICON_PATHS[this.name()]);
}

/** Every icon's name, in order. */
export const ICON_NAMES = (Object.keys(ICON_PATHS) as IconName[]).sort();
