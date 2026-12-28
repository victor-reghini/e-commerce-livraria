-- Período opcional da promoção (Central de Promoções): dias inteiros, no horário de Brasília, com o último dia incluído.
-- NULL = sem limite: promotional_price sem datas, como a versão anterior da aplicação grava, é promoção sem prazo.
-- Quem decide se a promoção vale hoje é a aplicação (ver Promotion.java); não há rotina agendada.
ALTER TABLE skus
    ADD COLUMN IF NOT EXISTS promotion_starts_on DATE,
    ADD COLUMN IF NOT EXISTS promotion_ends_on DATE;
