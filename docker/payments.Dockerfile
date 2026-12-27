# U8 / F22: the client's payment mock, unchanged (U8-I7). Built from the repository root:
#   docker build -f docker/payments.Dockerfile -t orderdesk-payments .
# The release tags it with the SHA-256 of data/mock_payments.py, so the tag changes only if the
# file does (and the file never changes: guard.yml checks it).
FROM python:3.12-slim
COPY data/mock_payments.py /srv/mock_payments.py
ENV PYTHONUNBUFFERED=1
EXPOSE 9000
CMD ["python", "/srv/mock_payments.py"]
