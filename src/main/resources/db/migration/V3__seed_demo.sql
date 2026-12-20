-- Demo data for cURL examples and the video walkthrough.

INSERT INTO customers (id, full_name, email, phone) VALUES
  (1, 'Nguyen Van An',  'an@example.com',   '0900000001'),
  (2, 'Tran Thi Bich',  'bich@example.com', '0900000002');

INSERT INTO vehicles (id, customer_id, vin, make, model, model_year) VALUES
  (1, 1, '1HGBH41JXMN109186', 'Toyota', 'Camry', 2021),
  (2, 2, '2T1BURHE0JC123456', 'Honda',  'Civic', 2019);
