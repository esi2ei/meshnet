FROM python:3.12.16-slim-bookworm
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app
COPY control-plane/requirements.txt /app/control-plane/requirements.txt
RUN pip install --no-cache-dir -r /app/control-plane/requirements.txt \
    && useradd --system --uid 10001 --create-home meshnet
COPY control-plane /app/control-plane
COPY gateway /app/gateway
COPY solana /app/solana
RUN mkdir -p /data && chown -R meshnet:meshnet /app /data
USER meshnet
WORKDIR /app/control-plane
EXPOSE 8080
CMD ["python", "server.py"]
