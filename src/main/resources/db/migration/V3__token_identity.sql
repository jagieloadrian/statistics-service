CREATE TABLE user_prefs (
    org_id smallint NOT NULL REFERENCES organizations (id),
    sub    text     NOT NULL,
    prefs  jsonb    NOT NULL,
    PRIMARY KEY (org_id, sub)
);

ALTER TABLE definitions ADD COLUMN owner_sub text;

CREATE TABLE dashboard_group_shares (
    org_id       smallint NOT NULL,
    dashboard_id text     NOT NULL,
    group_name   text     NOT NULL,
    PRIMARY KEY (org_id, dashboard_id, group_name)
);

UPDATE definitions
SET body = jsonb_set(body, '{visibility}', '"groups"')
WHERE kind = 'dashboard' AND body ->> 'visibility' = 'users';
