import { Component, ErrorHandler, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, withErrorBoundaries } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { BrokenPartComponent } from '../../shared/ui/broken-part/broken-part.component';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { BrokenPageComponent } from './broken-page.component';
import { GlobalErrorHandler } from './global-error-handler';

const broken = signal(true);

@Component({ selector: 'app-fragile', template: '{{ text() }}' })
class FragileComponent {
  text(): string {
    if (broken()) throw new Error('No data');
    return 'Working';
  }
}

@Component({ template: 'Fine' })
class FineComponent {}

@Component({
  imports: [FragileComponent, BrokenPartComponent],
  template: `<input>@boundary { <app-fragile /> } @error { <app-broken-part (retry)="$reset()" /> }`
})
class PageWithPartComponent {}

describe('Failures while drawing', () => {
  const showError = vi.fn();

  beforeEach(() => {
    broken.set(true);
    showError.mockClear();
    vi.spyOn(console, 'error').mockReturnValue(undefined);
    TestBed.configureTestingModule({
      rethrowApplicationErrors: false,
      providers: [
        { provide: OverlayManagerService, useValue: { showError } },
        { provide: ErrorHandler, useClass: GlobalErrorHandler },
        provideRouter([{ path: 'broken', component: FragileComponent }, { path: 'fine', component: FineComponent }],
          withErrorBoundaries({ defaultErrorComponent: BrokenPageComponent }))
      ]
    });
  });

  it('replaces only the page that failed, and the next one opens', async () => {
    const harness = await RouterTestingHarness.create('/broken');
    expect(harness.routeNativeElement?.textContent).toContain('This page stopped working');
    await harness.navigateByUrl('/fine');
    expect(harness.routeNativeElement?.textContent).toBe('Fine');
    expect(showError).not.toHaveBeenCalled();
  });

  it('keeps what someone typed beside a part that failed, and the part can be tried again', async () => {
    const fixture = TestBed.createComponent(PageWithPartComponent);
    await fixture.whenStable();
    const page: HTMLElement = fixture.nativeElement;
    page.querySelector('input')!.value = 'unsaved';
    expect(page.textContent).toContain('This part stopped working');
    broken.set(false);
    page.querySelector('button')!.click();
    await fixture.whenStable();
    expect(page.textContent).toContain('Working');
    expect(page.querySelector('input')!.value).toBe('unsaved');
    expect(showError).not.toHaveBeenCalled();
  });
});
