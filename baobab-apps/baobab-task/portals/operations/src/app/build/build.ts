import { ChangeDetectionStrategy, Component } from '@angular/core';
import { BbPageHeader } from '@baobab/ui-angular';

@Component({
  selector: 'app-build',
  imports: [BbPageHeader],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bb-page-header title="Build your own" description="This portal is an ordinary Angular app inside the Task app. Yours can be too." />
    <ol class="mt-6 grid gap-4 lg:grid-cols-3">
      @for (step of steps; track step.title) {
        <li class="bb-card p-5">
          <h2 class="text-sm font-semibold">{{ $index + 1 }}. {{ step.title }}</h2>
          <p class="mt-2 text-sm text-muted-foreground">{{ step.text }}</p>
          <code class="mt-4 block overflow-x-auto rounded-md bg-muted p-3 font-mono text-xs whitespace-nowrap">{{ step.command }}</code>
        </li>
      }
    </ol>
  `,
})
export class Build {
  protected readonly steps = [
    { title: 'Create it', text: 'An Angular project with sign-in and these components, inside your app.', command: 'baobab portal create --app my-app --name customer --path /customer' },
    { title: 'Work on it', text: 'Changes show as you save. Requests go to your running Baobab.', command: 'baobab portal dev --app my-app --name customer' },
    { title: 'Build it', text: "Baobab serves it at /customer/ and lists it on the app's page in Desk.", command: 'baobab portal build --app my-app --name customer' },
  ];
}
