from django.contrib.auth.password_validation import validate_password
from django.core.exceptions import ValidationError as DjangoValidationError
from rest_framework import filters, permissions, serializers, viewsets

from .models import User


class DriverAdministrationPermission(permissions.BasePermission):
    def has_permission(self, request, view):
        user = request.user
        return bool(
            user and user.is_authenticated and user.is_active
            and (user.is_superuser or user.role == User.Role.ADMIN)
        )


class DriverAdministrationSerializer(serializers.ModelSerializer):
    password = serializers.CharField(write_only=True, required=False, trim_whitespace=False)

    class Meta:
        model = User
        fields = ("id", "username", "first_name", "last_name", "email", "is_active", "password")
        read_only_fields = ("id",)

    def validate(self, attrs):
        unexpected = set(self.initial_data) - set(self.fields)
        if unexpected:
            raise serializers.ValidationError({key: "Este campo não pode ser enviado." for key in unexpected})
        password = attrs.get("password")
        if self.instance is None and not password:
            raise serializers.ValidationError({"password": "Informe uma senha para o motorista."})
        if password is not None:
            user = self.instance or User(
                username=attrs.get("username", ""),
                first_name=attrs.get("first_name", ""),
                last_name=attrs.get("last_name", ""),
                email=attrs.get("email", ""),
            )
            try:
                validate_password(password, user=user)
            except DjangoValidationError as error:
                raise serializers.ValidationError({"password": error.messages}) from error
        return attrs

    def create(self, validated_data):
        return User.objects.create_user(role=User.Role.DRIVER, **validated_data)

    def update(self, instance, validated_data):
        password = validated_data.pop("password", None)
        for field, value in validated_data.items():
            setattr(instance, field, value)
        if password is not None:
            instance.set_password(password)
        instance.save()
        return instance


class DriverViewSet(viewsets.ModelViewSet):
    queryset = User.objects.filter(role=User.Role.DRIVER, is_staff=False, is_superuser=False).order_by("username", "id")
    serializer_class = DriverAdministrationSerializer
    permission_classes = [DriverAdministrationPermission]
    http_method_names = ["get", "post", "patch", "head", "options"]
    filter_backends = [filters.SearchFilter]
    search_fields = ["username", "first_name", "last_name", "email"]
