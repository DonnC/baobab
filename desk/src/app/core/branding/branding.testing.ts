import { Provider, signal } from '@angular/core';

import { BrandingService } from './branding.service';

/** Built-in branding without the /api/branding request, for specs that are not about branding. */
export function provideTestBranding(): Provider {
  const stub: Partial<BrandingService> = {
    productName: signal('Baobab'),
    deskName: signal('Baobab Desk'),
    logo: signal('logo.png'),
    logoOnDark: signal('logo.png'),
    poweredBy: signal(false),
    load: () => Promise.resolve(),
    apply: () => undefined
  };
  return { provide: BrandingService, useValue: stub };
}
