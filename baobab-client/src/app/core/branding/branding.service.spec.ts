import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { BrandingService, brandScale, channels, readableOn } from './branding.service';

describe('BrandingService', () => {
  let service: BrandingService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(BrandingService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    service.apply({ productName: 'Baobab', brandColor: null, sidebarColor: null, logoUrl: null, logoDarkUrl: null,
      faviconUrl: null, supportUrl: null, showPoweredBy: true });
    http.verify();
  });

  it('reads only six-digit hex colours', () => {
    expect(channels('#16895a')).toEqual([22, 137, 90]);
    expect(channels('red')).toBeNull();
    expect(channels('#fff')).toBeNull();
    expect(channels('#16895a;background:url(x)')).toBeNull();
  });

  it('derives darker and lighter shades from the brand colour', () => {
    const scale = brandScale([30, 64, 175]);
    expect(scale['100'].every((value, index) => value > [30, 64, 175][index])).toBeTrue();
    expect(scale['900'].every((value, index) => value < [30, 64, 175][index])).toBeTrue();
  });

  it('picks the readable text colour', () => {
    expect(readableOn([22, 60, 140])).toEqual([255, 255, 255]);
    expect(readableOn([250, 220, 90])).toEqual([24, 27, 36]);
  });

  it('applies the site branding to the page', async () => {
    const loading = service.load();
    http.expectOne('/api/branding').flush({
      productName: 'Acme Works', brandColor: '#1E40AF', sidebarColor: '#111827', logoUrl: '/files/public/default/1/logo.png',
      logoDarkUrl: null, faviconUrl: null, supportUrl: 'https://help.acme.example', showPoweredBy: true
    });
    await loading;

    const root = document.documentElement.style;
    expect(root.getPropertyValue('--bb-brand')).toBe('30 64 175');
    expect(root.getPropertyValue('--bb-brand-foreground')).toBe('255 255 255');
    expect(root.getPropertyValue('--bb-sidebar')).toBe('17 24 39');
    // Form buttons darken on hover from the brand, not from the built-in green; success stays green.
    expect(root.getPropertyValue('--vf-primary-700')).toBe(brandScale([30, 64, 175])['700'].join(' '));
    expect(root.getPropertyValue('--vf-success-600')).toBe('22 137 90');
    expect(document.title).toBe('Acme Works');
    expect(service.deskName()).toBe('Acme Works');
    expect(service.logoOnDark()).toBe('/files/public/default/1/logo.png');
    expect(service.poweredBy()).toBeTrue();
  });

  it('keeps the built-in look when nothing is configured or the server is unreachable', async () => {
    const loading = service.load();
    http.expectOne('/api/branding').error(new ProgressEvent('offline'));
    await loading;

    expect(service.deskName()).toBe('Baobab Desk');
    expect(service.logo()).toBe('logo.png');
    expect(service.poweredBy()).toBeFalse();
    expect(document.documentElement.style.getPropertyValue('--bb-brand')).toBe('');
    expect(document.documentElement.style.getPropertyValue('--vf-primary-700')).toBe('');
  });
});
