import { HttpErrorResponse } from '@angular/common/http';
import { needsConfirmation, safeBack } from './identity-confirmation';

describe('identity confirmation', () => {
  it('returns only to a path on this site', () => {
    expect(safeBack('/desk-ui/desk/documents/InstalledApp/task', '/desk-ui/desk')).toBe('/desk-ui/desk/documents/InstalledApp/task');
    for (const away of [null, '', 'https://evil.example/', '//evil.example/x', '/\\evil.example', 'javascript:alert(1)'])
      expect(safeBack(away, '/desk-ui/desk')).toBe('/desk-ui/desk');
  });

  it('knows the server asked for a confirmation', () => {
    expect(needsConfirmation(new HttpErrorResponse({ status: 403, error: { code: 'BB-17' } }))).toBe(true);
    expect(needsConfirmation(new HttpErrorResponse({ status: 403, error: { code: 'BB-20' } }))).toBe(false);
    expect(needsConfirmation(new Error('no'))).toBe(false);
  });
});
