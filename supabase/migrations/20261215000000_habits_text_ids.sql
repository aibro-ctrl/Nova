-- =====================================================================
-- Дневные показатели здоровья: принимаем id не только в виде uuid.
--
-- Ранняя сборка давала шагам, сну, пульсу и весу стабильные id вида
-- «day-steps-34acf820…». Серверная таблица habits хранила id как uuid,
-- поэтому такие строки отклонялись с ошибкой 22P02 «invalid input syntax
-- for type uuid» и синхронизация здоровья у людей не проходила.
--
-- Новые сборки присылают обычный uuid, а этой миграцией колонка становится
-- текстовой: старые установленные клиенты со своими прежними id снова
-- синхронизируются без обновления. Остальные поля и триггер не меняются.
-- =====================================================================

do $$
begin
  if exists (
    select 1
    from information_schema.columns
    where table_schema = 'public'
      and table_name = 'habits'
      and column_name = 'id'
      and data_type = 'uuid'
  ) then
    alter table public.habits alter column id type text using id::text;
  end if;
end;
$$;

-- PostgREST кэширует типы колонок: без сброса он ещё какое-то время считал бы id uuid.
notify pgrst, 'reload schema';
