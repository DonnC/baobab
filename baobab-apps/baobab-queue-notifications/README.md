# Queue Notifications (example)

An example app that adds a notification provider through Baobab's channel interface. It hands email and SMS
deliveries to a Kafka topic, so a service you already run does the sending. Baobab keeps the notification log,
retries and statuses; the consumer only sends.

Notifications are experimental, so this example may change with them.

## Try it

```bash
baobab app enable baobab-queue-notifications
baobab up --no-setup
```

In Desk, add a **Notification Channel** with type `sms` (or `email`), provider `kafka`, and settings:

```json
{ "bootstrap_servers": "broker:9092", "topic": "sms.outbound" }
```

For a broker with SASL/PLAIN, add `"username": "baobab"` and put the password in the channel's Secret.
`security_protocol` defaults to `SASL_SSL` with a username and `PLAINTEXT` without.

## What the consumer receives

The record key is the delivery id. It stays the same when Baobab retries, so the consumer can drop a repeat.
The value is JSON:

```json
{
  "delivery_id": "…", "notification": "…", "tenant": "default", "event": "code.sent",
  "channel_type": "sms", "to": "+26377123", "subject": "Code", "text": "Your code is 4821",
  "link": "/desk/app/Task/T-1", "document_type": "Task", "document": "T-1",
  "priority": "NORMAL", "data": {}
}
```

Email records also carry `html`.

## How it works

- `KafkaNotificationChannel` implements `BaobabNotificationChannel`. `KafkaSmsChannel` and `KafkaEmailChannel`
  register it as provider `kafka` for the `sms` and `email` types.
- `KafkaProducers` keeps one producer per broker connection and closes them when Baobab stops.
- A broker that cannot be reached is a retryable failure; an oversized message fails for good.

For another queue, such as RabbitMQ or a cloud queue, keep the same shape and change the producer.

## Tests

```bash
./mvnw -f baobab-apps/baobab-queue-notifications/pom.xml test
```

The tests use Kafka's `MockProducer`, so they need no broker.
