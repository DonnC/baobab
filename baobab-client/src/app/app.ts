import { JsonPipe } from '@angular/common';
import { Component } from '@angular/core';
import { VfRenderer, VfToastOutlet, DocumentDefinition } from 'vant-flow';

@Component({
  selector: 'app-root',
  imports: [JsonPipe, VfRenderer, VfToastOutlet],
  templateUrl: './app.html',
  styleUrl: './app.css'
})
export class App {
  protected readonly schema: DocumentDefinition = {
    name: 'Contact',
    module: 'Core',
    description: 'Bare Baobab client starter wired to the local Vant Flow library.',
    sections: [
      {
        id: 'section_identity',
        label: 'Identity',
        columns_count: 2,
        columns: [
          {
            id: 'column_left',
            fields: [
              {
                id: 'field_first_name',
                fieldname: 'first_name',
                fieldtype: 'Data',
                label: 'First Name',
                mandatory: true,
                indexed: true,
                unique: false
              },
              {
                id: 'field_email',
                fieldname: 'email',
                fieldtype: 'Data',
                label: 'Email',
                placeholder: 'person@example.com',
                regex: 'Email'
              }
            ]
          },
          {
            id: 'column_right',
            fields: [
              {
                id: 'field_status',
                fieldname: 'status',
                fieldtype: 'Select',
                label: 'Status',
                options: 'Lead\nCustomer\nPartner',
                default: 'Lead'
              },
              {
                id: 'field_notes',
                fieldname: 'notes',
                fieldtype: 'Text',
                label: 'Notes',
                placeholder: 'A calm place to start modeling your resource.'
              }
            ]
          }
        ]
      }
    ],
    actions: {
      submit: {
        label: 'Save Draft',
        visible: true,
        type: 'primary'
      }
    }
  };

  protected lastSubmission: Record<string, unknown> | null = null;

  protected captureSubmission(event: any) {
    this.lastSubmission = event
      ? {
          action: event.action,
          buttonName: event.buttonName,
          source: event.source,
          data: event.data,
          rawData: event.rawData
        }
      : null;
  }
}
