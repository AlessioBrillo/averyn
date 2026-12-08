-- Title and description of an activity (TDD-0019): written by the owner only, they follow the visibility.
ALTER TABLE activities
    ADD COLUMN title       text CHECK (char_length(title) BETWEEN 1 AND 80),
    ADD COLUMN description text CHECK (char_length(description) BETWEEN 1 AND 1000);
