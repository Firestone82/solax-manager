-- Who a report run mailed the report to and who it did not reach (JSON lists of an address and
-- its template), so the failed ones can be sent again. NULL in the runs made before.
ALTER TABLE report_run ADD COLUMN delivered TEXT;
ALTER TABLE report_run ADD COLUMN undelivered TEXT;
