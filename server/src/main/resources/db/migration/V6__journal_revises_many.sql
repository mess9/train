-- Запись журнала пересматривает несколько решений (ADR 0014): одной записью закрыть все
-- отработавшие по упражнению, чтобы действующих оставалось мало. Прежняя ссылка — список из одного.
-- У массива нет внешнего ключа: окончательное удаление корзины вычищает ссылки само
alter table journal_entry add column revises_ids uuid[] not null default '{}';
update journal_entry set revises_ids = array[revises] where revises is not null;
drop index journal_revises;
alter table journal_entry drop column revises;
alter table journal_entry rename column revises_ids to revises;
create index journal_revises on journal_entry using gin (revises);
