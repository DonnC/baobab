import { JsonPipe } from '@angular/common';
import { Component, computed, signal } from '@angular/core';
import {
  DocumentDefinition,
  DocumentField,
  VfRenderer,
  VfToastOutlet,
  extractBaobabDocumentContract
} from 'vant-flow';

type DeskView = 'workspace' | 'list' | 'form' | 'dev';

interface ModuleCard {
  name: string;
  description: string;
  openCount: number;
  accent: string;
  mark: string;
}

interface ListRow {
  id: string;
  subject: string;
  customer_name: string;
  assigned_technician: string;
  priority: string;
  scheduled_date: string;
  status: string;
  updated: string;
}

interface ActivityItem {
  title: string;
  detail: string;
  time: string;
  tone: 'green' | 'blue' | 'slate' | 'amber';
}

@Component({
  selector: 'app-root',
  imports: [JsonPipe, VfRenderer, VfToastOutlet],
  templateUrl: './app.html',
  styleUrl: './app.css'
})
export class App {
  protected readonly activeView = signal<DeskView>('workspace');
  protected readonly contractOpen = signal(false);
  protected readonly selectedModule = signal('Field Service');
  protected readonly lastSubmission = signal<Record<string, unknown> | null>(null);

  protected readonly modules: ModuleCard[] = [
    { name: 'Field Service', description: 'Work orders, dispatch, SLAs', openCount: 12, accent: 'emerald', mark: 'FS' },
    { name: 'Fleet Control', description: 'Vehicles, drivers, telemetry', openCount: 4, accent: 'blue', mark: 'FC' },
    { name: 'Inventory', description: 'Stock, warehouses, transfers', openCount: 27, accent: 'amber', mark: 'IN' },
    { name: 'HR Management', description: 'Employees, leave, payroll', openCount: 3, accent: 'violet', mark: 'HR' },
    { name: 'Accounts', description: 'AR/AP, journals, taxes', openCount: 9, accent: 'rose', mark: 'AC' },
    { name: 'Projects', description: 'Plans, tasks, billing', openCount: 5, accent: 'cyan', mark: 'PR' }
  ];

  protected readonly sidebarModules = ['Field Service', 'Fleet Control', 'Inventory', 'HR Management', 'Accounts', 'Projects'];

  protected readonly filters = ['Status: Open, In Progress', 'Assigned: Sarah Jenkins', 'Priority: High'];

  protected readonly rows: ListRow[] = [
    {
      id: 'WO-2026-0042',
      subject: 'Hydraulic Pump Diagnostics',
      customer_name: 'Global Logistics Corp',
      assigned_technician: 'Sarah Jenkins',
      priority: 'High',
      scheduled_date: '14 Feb 2026',
      status: 'In Progress',
      updated: '2m ago'
    },
    {
      id: 'WO-2026-0041',
      subject: 'Brake Fluid Replacement',
      customer_name: 'Northline Transport',
      assigned_technician: 'Marcus Thorne',
      priority: 'Medium',
      scheduled_date: '13 Feb 2026',
      status: 'Draft',
      updated: '1h ago'
    },
    {
      id: 'WO-2026-0040',
      subject: 'Annual Inspection - Compressor C-12',
      customer_name: 'Apex Mining',
      assigned_technician: 'Aiko Tanaka',
      priority: 'Normal',
      scheduled_date: '12 Feb 2026',
      status: 'Completed',
      updated: '3h ago'
    },
    {
      id: 'WO-2026-0039',
      subject: 'Emergency Coolant Leak',
      customer_name: 'Central Cold Chain',
      assigned_technician: 'Diego Vasquez',
      priority: 'Urgent',
      scheduled_date: '11 Feb 2026',
      status: 'Urgent',
      updated: '5h ago'
    },
    {
      id: 'WO-2026-0038',
      subject: 'Quarterly Firmware Update',
      customer_name: 'Precision Plastics',
      assigned_technician: 'Sarah Jenkins',
      priority: 'High',
      scheduled_date: '10 Feb 2026',
      status: 'Pending Review',
      updated: 'Yesterday'
    }
  ];

  protected readonly activity: ActivityItem[] = [
    {
      title: 'Status Change',
      detail: 'Sarah Jenkins changed status from Draft to In Progress.',
      time: '2h ago',
      tone: 'green'
    },
    {
      title: 'Attachment Added',
      detail: 'signature.png was attached during the last site visit.',
      time: '5h ago',
      tone: 'slate'
    },
    {
      title: 'Field Updated',
      detail: 'Priority was raised to High after diagnostics review.',
      time: '6h ago',
      tone: 'blue'
    },
    {
      title: 'Record Created',
      detail: 'The work order was generated from the service desk queue.',
      time: 'Yesterday',
      tone: 'amber'
    }
  ];

  protected readonly devDocuments = [
    {
      name: 'Work Order',
      description: 'Primary operational document rendered in desk and list view.',
      status: 'Active Schema'
    },
    {
      name: 'Service Checklist',
      description: 'Child DocType used inside a work order line-by-line checklist.',
      status: 'Child DocType'
    },
    {
      name: 'Customer Asset',
      description: 'Linked document for equipment, serials, and service history.',
      status: 'Linked Resource'
    }
  ];

  protected readonly schema: DocumentDefinition = {
    name: 'Work Order',
    module: 'Field Service',
    description: 'Desk-authored document. Baobab generates services, schema, and migrations after save.',
    sections: [
      {
        id: 'section_general',
        label: 'General Information',
        description: 'Customer and service classification',
        columns_count: 2,
        columns: [
          {
            id: 'general_left',
            fields: [
              {
                id: 'field_customer_name',
                fieldname: 'customer_name',
                fieldtype: 'Data',
                label: 'Customer Name',
                mandatory: true,
                in_list_view: true
              },
              {
                id: 'field_priority',
                fieldname: 'priority',
                fieldtype: 'Select',
                label: 'Priority',
                options: 'Normal\nMedium\nHigh\nUrgent',
                default: 'Normal',
                in_list_view: true
              }
            ]
          },
          {
            id: 'general_right',
            fields: [
              {
                id: 'field_service_type',
                fieldname: 'service_type',
                fieldtype: 'Select',
                label: 'Service Type',
                options: 'Standard Maintenance\nEmergency Repair\nInspection\nInstallation',
                mandatory: true
              },
              {
                id: 'field_scheduled_date',
                fieldname: 'scheduled_date',
                fieldtype: 'Date',
                label: 'Scheduled Date',
                in_list_view: true
              }
            ]
          }
        ]
      },
      {
        id: 'section_assignment',
        label: 'Assignment & Site',
        description: 'Where and who',
        columns_count: 2,
        columns: [
          {
            id: 'assignment_left',
            fields: [
              {
                id: 'field_site_location',
                fieldname: 'site_location',
                fieldtype: 'Data',
                label: 'Site Location',
                mandatory: true
              },
              {
                id: 'field_estimated_hours',
                fieldname: 'estimated_hours',
                fieldtype: 'Float',
                label: 'Estimated Hours',
                default: 4.5
              }
            ]
          },
          {
            id: 'assignment_right',
            fields: [
              {
                id: 'field_assigned_technician',
                fieldname: 'assigned_technician',
                fieldtype: 'Link',
                label: 'Assigned Technician',
                options: 'Technician',
                in_list_view: true,
                mandatory: true
              },
              {
                id: 'field_customer_asset',
                fieldname: 'customer_asset',
                fieldtype: 'Link',
                label: 'Customer Asset',
                options: 'Customer Asset'
              }
            ]
          }
        ]
      },
      {
        id: 'section_execution',
        label: 'Execution Notes',
        description: 'Service details and lookup assistance',
        columns_count: 2,
        columns: [
          {
            id: 'execution_left',
            fields: [
              {
                id: 'field_fault_description',
                fieldname: 'fault_description',
                fieldtype: 'Text',
                label: 'Fault Description',
                mandatory: true
              },
              {
                id: 'field_service_template',
                fieldname: 'service_template',
                fieldtype: 'Url',
                label: 'Service Template Lookup',
                placeholder: 'Lookup a remote template or playbook'
              }
            ]
          },
          {
            id: 'execution_right',
            fields: [
              {
                id: 'field_attachments',
                fieldname: 'attachments',
                fieldtype: 'Attach',
                label: 'Attachments'
              },
              {
                id: 'field_completion_notes',
                fieldname: 'completion_notes',
                fieldtype: 'Text Editor',
                label: 'Completion Notes'
              }
            ]
          }
        ]
      }
    ],
    actions: {
      submit: {
        label: 'Save Record',
        visible: true,
        type: 'primary'
      }
    }
  };

  protected readonly listViewFields = computed(() => this.collectFields(this.schema).filter(field => field.in_list_view));

  protected readonly baobabContract = computed(() => extractBaobabDocumentContract(this.schema));

  protected readonly listColumns = computed(() => {
    const dynamicColumns = this.listViewFields().map(field => ({
      key: field.fieldname as keyof ListRow,
      label: this.toColumnLabel(field.label || field.fieldname)
    }));

    return [
      { key: 'id' as const, label: 'ID' },
      { key: 'subject' as const, label: 'Subject' },
      ...dynamicColumns,
      { key: 'status' as const, label: 'Status' },
      { key: 'updated' as const, label: 'Updated' }
    ];
  });

  protected setActiveView(view: DeskView): void {
    this.activeView.set(view);
  }

  protected openModule(name: string): void {
    this.selectedModule.set(name);
    this.activeView.set(name === 'Field Service' ? 'list' : 'workspace');
  }

  protected openForm(): void {
    this.activeView.set('form');
  }

  protected toggleContract(): void {
    this.contractOpen.update(open => !open);
  }

  protected captureSubmission(event: any): void {
    this.lastSubmission.set(
      event
        ? {
            action: event.action,
            buttonName: event.buttonName,
            source: event.source,
            data: event.data,
            rawData: event.rawData
          }
        : null
    );
  }

  protected trackByLabel(_: number, value: string): string {
    return value;
  }

  protected trackByColumn(_: number, value: { key: string; label: string }): string {
    return value.key;
  }

  protected uppercase(value: string): string {
    return value.toUpperCase();
  }

  protected badgeClass(status: string): string {
    switch (status) {
      case 'In Progress':
        return 'bg-emerald-50 text-emerald-700 ring-emerald-200';
      case 'Draft':
        return 'bg-slate-100 text-slate-600 ring-slate-200';
      case 'Completed':
        return 'bg-blue-50 text-blue-700 ring-blue-200';
      case 'Urgent':
        return 'bg-rose-50 text-rose-600 ring-rose-200';
      default:
        return 'bg-amber-50 text-amber-700 ring-amber-200';
    }
  }

  protected activityToneClass(tone: ActivityItem['tone']): string {
    switch (tone) {
      case 'green':
        return 'bg-emerald-500';
      case 'blue':
        return 'bg-blue-500';
      case 'amber':
        return 'bg-amber-400';
      default:
        return 'bg-slate-300';
    }
  }

  private collectFields(document: DocumentDefinition): DocumentField[] {
    return document.sections.flatMap(section => section.columns.flatMap(column => column.fields));
  }

  private toColumnLabel(label: string): string {
    return label.replace(/\s+/g, ' ').trim();
  }
}
