import { ChangeDetectionStrategy, Component, inject, provideZonelessChangeDetection, signal } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import {
  BbAvatar, BbBrokenPart, BbDatetime, BbDialog, BbEmptyState, BbIcon, BbMenu, BbOverlay, BbOverlayOutlet, BbPageHeader, BbStatusBadge,
  ICON_NAMES, MenuChoice, StatusTone
} from '@baobab/ui-angular';

/** Every shared component on one page, to look at and try with the keyboard: `npm run ui`. */
@Component({
  selector: 'ui-catalogue',
  imports: [BbAvatar, BbBrokenPart, BbDatetime, BbDialog, BbEmptyState, BbIcon, BbMenu, BbOverlayOutlet, BbPageHeader, BbStatusBadge],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main>
      <bb-page-header title="Baobab components" description="What Desk and app portals are made of.">
        <button type="button" class="bb-btn">Secondary</button>
        <button type="button" class="bb-btn bb-btn-primary" (click)="open.set(true)">Open a dialog</button>
      </bb-page-header>

      <section><h2>Buttons <code>bb-btn</code></h2><div class="row">
        <button type="button" class="bb-btn">Plain</button>
        <button type="button" class="bb-btn bb-btn-primary">Primary</button>
        <button type="button" class="bb-btn bb-btn-ghost">Ghost</button>
        <button type="button" class="bb-btn bb-btn-danger">Danger</button>
        <button type="button" class="bb-btn" disabled>Disabled</button>
        <button type="button" class="bb-btn bb-btn-icon" aria-label="Add" title="Add"><bb-icon name="plus" [size]="16" /></button>
      </div></section>

      <section><h2>Controls <code>bb-input bb-select bb-textarea</code></h2>
        <label class="bb-label" for="name">Name</label><input id="name" class="bb-input" placeholder="Ann Moyo">
        <label class="bb-label" for="kind">Kind</label><select id="kind" class="bb-select"><option>First</option><option>Second</option></select>
        <label class="bb-label" for="notes">Notes</label><textarea id="notes" class="bb-textarea"></textarea>
      </section>

      <section><h2>Status <code>bb-status-badge</code></h2><div class="row">
        @for (value of statuses; track value) { <bb-status-badge [label]="value" /> }
      </div><br><div class="row">
        @for (tone of tones; track tone) { <bb-status-badge [label]="tone" [tone]="tone" size="md" /> }
      </div></section>

      <section><h2>Menu <code>bb-menu</code></h2><div class="row"><bb-menu label="Actions" align="start" [choices]="choices"><bb-icon name="settings" [size]="16" /></bb-menu></div></section>

      <section><h2>Confirmation and messages <code>BbOverlay</code></h2><div class="row">
        <button type="button" class="bb-btn" (click)="confirm()">Confirm</button>
        <button type="button" class="bb-btn" (click)="overlay.showSuccess('Saved', 'Your changes are kept.')">Success</button>
        <button type="button" class="bb-btn" (click)="overlay.showError('Not saved', 'Someone changed it first.', '7K4M2Q', 'BB-32')">Error</button>
      </div></section>

      <section><h2>People and time <code>bb-avatar bb-datetime</code></h2><div class="row">
        <bb-avatar name="Ann Moyo" /> <bb-avatar name="ben@example.org" [size]="24" />
        <bb-datetime [value]="earlier" />
      </div></section>

      <section><h2>Nothing to show <code>bb-empty-state</code></h2><bb-empty-state title="No tasks" message="Tasks you are given appear here." action="New task" /></section>
      <section><h2>Failed part <code>bb-broken-part</code></h2><bb-broken-part /></section>

      <section><h2>Icons <code>bb-icon</code></h2><div class="icons">
        @for (name of icons; track name) { <span><bb-icon [name]="name" /> {{ name }}</span> }
      </div></section>
    </main>

    @if (open()) {
      <bb-dialog title="New task" size="sm" (closed)="open.set(false)" #dialog>
        <label class="bb-label" for="subject">Subject</label><input id="subject" class="bb-input">
        <button type="button" bbDialogActions class="bb-btn" (click)="dialog.close()">Cancel</button>
        <button type="button" bbDialogActions class="bb-btn bb-btn-primary" (click)="dialog.close()">Create</button>
      </bb-dialog>
    }
    <bb-overlay-outlet />
  `
})
class Catalogue {
  protected readonly overlay = inject(BbOverlay);
  protected readonly open = signal(false);
  protected readonly icons = ICON_NAMES;
  protected readonly statuses = ['Open', 'In Progress', 'Done', 'Blocked', 'Closed', 'Apples', 'Pears'];
  protected readonly tones: StatusTone[] = ['success', 'warning', 'danger', 'info', 'neutral', 'violet', 'teal', 'pink', 'sky'];
  protected readonly earlier = new Date(Date.now() - 3 * 3600_000).toISOString();
  protected readonly choices: MenuChoice[] = [
    { label: 'Copy', icon: 'copy', run: () => this.overlay.showInfo('Copied', 'Paste it anywhere.') },
    { label: 'Delete', icon: 'trash', danger: true, run: () => this.confirm() }
  ];

  protected confirm(): void {
    this.overlay.confirm('This cannot be undone.', 'Delete the task?')
      .subscribe(yes => this.overlay.showInfo(yes ? 'Deleted' : 'Kept', yes ? 'The task is gone.' : 'Nothing changed.'));
  }
}

void bootstrapApplication(Catalogue, { providers: [provideZonelessChangeDetection()] });
