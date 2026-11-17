from django.core.validators import (
    MaxValueValidator,
    MinValueValidator,
)
from django.db import models


class Place(models.Model):
    name = models.CharField(
        "Nome",
        max_length=150,
    )

    address = models.CharField(
        "Endereço de referência",
        max_length=255,
        blank=True,
    )

    latitude = models.DecimalField(
        "Latitude",
        max_digits=10,
        decimal_places=7,
        validators=[
            MinValueValidator(-90),
            MaxValueValidator(90),
        ],
    )

    longitude = models.DecimalField(
        "Longitude",
        max_digits=10,
        decimal_places=7,
        validators=[
            MinValueValidator(-180),
            MaxValueValidator(180),
        ],
    )

    radius_m = models.PositiveIntegerField(
        "Raio de referência em metros",
        default=100,
        validators=[
            MinValueValidator(10),
            MaxValueValidator(5000),
        ],
    )

    is_active = models.BooleanField(
        "Ativo",
        default=True,
    )

    created_at = models.DateTimeField(
        "Criado em",
        auto_now_add=True,
    )

    updated_at = models.DateTimeField(
        "Atualizado em",
        auto_now=True,
    )

    class Meta:
        ordering = ["name", "id"]
        verbose_name = "Local"
        verbose_name_plural = "Locais"

    def __str__(self):
        return self.name