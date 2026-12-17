import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { MenuChoice, MenuComponent } from './menu.component';

const ran = vi.fn();

@Component({ imports: [MenuComponent], template: '<app-menu label="Options" [choices]="choices">…</app-menu>' })
class HostComponent {
  readonly choices: MenuChoice[] = ['Copy', 'Delete'].map(label => ({ label, icon: 'plus', run: () => ran(label) }));
}

describe('Menu', () => {
  it('opens and runs a choice with the keyboard, and Escape closes it without running one', async () => {
    const fixture = TestBed.createComponent(HostComponent);
    document.body.append(fixture.nativeElement);
    await fixture.whenStable();
    const page: HTMLElement = fixture.nativeElement;
    const button = page.querySelector('button')!;
    const press = async (key: string) => {
      document.activeElement!.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));
      await fixture.whenStable();
    };
    button.focus();
    await press('ArrowDown');
    expect(button.getAttribute('aria-expanded')).toBe('true');
    expect(document.activeElement!.textContent).toContain('Copy');
    await press('Escape');
    expect(button.getAttribute('aria-expanded')).toBe('false');
    expect(ran).not.toHaveBeenCalled();

    await press('ArrowDown');
    await press('ArrowDown');
    await press('Enter');
    expect(ran).toHaveBeenCalledExactlyOnceWith('Delete');
    expect(document.activeElement).toBe(button);
  });
});
