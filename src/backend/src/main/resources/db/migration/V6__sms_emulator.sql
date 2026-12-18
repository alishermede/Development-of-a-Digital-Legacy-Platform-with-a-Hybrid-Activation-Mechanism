-- DIP-42: the SMS emulator (stage plan, 3.2). A test phone that started the emulator bot and shared its own contact:
-- what the system would send to this number by SMS goes to this Telegram user. Development only; a real SMS
-- provider needs no such table.
create table sms_emulator_number (
    phone             text        primary key check (phone ~ '^\+7[0-9]{10}$'),
    telegram_user_id  bigint      not null,
    subscribed_at     timestamptz not null,
    constraint sms_emulator_number_telegram_user_id_key unique (telegram_user_id)
);
