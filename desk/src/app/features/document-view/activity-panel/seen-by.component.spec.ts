import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SeenByComponent } from './seen-by.component';

describe('SeenByComponent', () => {
  it('asks once for the record and says how many people saw it', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(SeenByComponent);
    fixture.componentRef.setInput('documentType', 'Salary Slip');
    fixture.componentRef.setInput('documentName', 'SS-001');
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/usage/seen/Salary%20Slip/SS-001').flush({ people: 14 });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Seen by 14 people this week');
  });

  it('shows nothing for a type that does not track views', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(SeenByComponent);
    fixture.componentRef.setInput('documentType', 'Task');
    fixture.componentRef.setInput('documentName', 'T-1');
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/usage/seen/Task/T-1').flush({ people: -1 });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent.trim()).toBe('');
  });
});
