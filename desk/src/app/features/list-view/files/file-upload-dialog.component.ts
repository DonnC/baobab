import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

import { folderName } from './file-format';

/** Asks whether a file goes up private or public before it is uploaded into the open folder. */
@Component({
  selector: 'app-file-upload-dialog',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="fixed inset-0 z-50 flex items-center justify-center bg-foreground/10 backdrop-blur-xs">
      <section class="w-[28rem] overflow-hidden rounded-xl border border-border bg-card shadow-2xl" role="dialog" aria-label="Upload file">
        <div class="flex items-center justify-between border-b border-border px-5 py-4">
          <span class="text-sm font-semibold text-foreground">Upload file</span>
          <button type="button" (click)="cancelled.emit()" title="Close"
            class="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
            <bb-icon name="x" [size]="14" />
          </button>
        </div>
        <div class="space-y-4 px-5 py-5">
          <div class="rounded-lg border border-border bg-muted px-4 py-3">
            <p class="truncate text-sm font-medium text-foreground">{{ file().name }}</p>
            <p class="mt-0.5 text-xs text-muted-foreground">Into {{ folderLabel() }}</p>
          </div>
          <label class="flex items-center justify-between rounded-lg border border-border bg-background px-4 py-3">
            <span>
              <span class="block text-xs font-semibold text-foreground">Private file</span>
              <span class="mt-0.5 block text-[11px] text-muted-foreground">Only people signed in who may read it can open it.</span>
            </span>
            <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600"
              [checked]="privateFile()" (change)="privateFile.set($any($event.target).checked)">
          </label>
        </div>
        <div class="flex justify-end gap-2 border-t border-border px-5 py-4">
          <button type="button" (click)="cancelled.emit()"
            class="rounded-md border border-border px-3 py-1.5 text-xs font-medium text-muted-foreground hover:bg-accent hover:text-foreground">Cancel</button>
          <button type="button" (click)="confirmed.emit(privateFile())" [disabled]="busy()"
            class="rounded-md bg-primary px-3 py-1.5 text-xs font-semibold text-primary-foreground hover:opacity-90 disabled:opacity-50">
            {{ busy() ? 'Uploading...' : 'Upload' }}
          </button>
        </div>
      </section>
    </div>
  `
})
export class FileUploadDialogComponent {
  readonly file = input.required<File>();
  readonly folder = input('');
  readonly busy = input(false);
  readonly confirmed = output<boolean>();
  readonly cancelled = output<void>();

  protected readonly privateFile = signal(true);

  protected folderLabel(): string {
    return folderName(this.folder());
  }
}
